package org.coderush;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;


/**
 * Circular buffer pool with 3-region eviction policy
 *
 * Memory layout:
 * [Head]----[Second-chance]----[Tail]
 * | | |
 * Eviction Copy-on-access In-place update
 * zone (10%) (90%)
 */
// paper: https://vldb.org/pvldb/vol17/p3442-hao.pdf
public class CircularBufferPool {

    private static final long DEFAULT_POOL_SIZE = 2L * 1024 * 1024 * 1024; // 2GB
    private static final double COPY_ON_ACCESS_RATIO = 0.10; // 10%

    private final long poolSize;
    private final long copyOnAccessThreshold;

    private final AtomicLong headAddr;
    private final AtomicLong secondChanceAddr;
    private final AtomicLong tailAddr;

    private final ConcurrentLinkedQueue<Long> freeList;
    private final MappingTable mappingTable;

    private final AtomicLong allocations;
    private final AtomicLong evictions;
    private final AtomicLong hits;
    private final AtomicLong misses;

    private final ConcurrentHashMap<Long, MiniPage> memory;

    public CircularBufferPool() {
        this(DEFAULT_POOL_SIZE);
    }

    public CircularBufferPool(long poolSize) {
        this.poolSize = poolSize;
        this.copyOnAccessThreshold = (long) (poolSize * COPY_ON_ACCESS_RATIO);

        this.headAddr = new AtomicLong(0);
        this.secondChanceAddr = new AtomicLong(0);
        this.tailAddr = new AtomicLong(0);

        this.freeList = new ConcurrentLinkedQueue<>();
        this.mappingTable = new MappingTable();

        this.allocations = new AtomicLong(0);
        this.evictions = new AtomicLong(0);
        this.hits = new AtomicLong(0);
        this.misses = new AtomicLong(0);

        this.memory = new ConcurrentHashMap<>();
    }

    /**
     * Lock-free allocation using CAS
     */
    public long allocate(int size) {
        Long freeAddr = freeList.poll();
        if (freeAddr != null) {
            return freeAddr;
        }

        while (true) {
            long currentTail = tailAddr.get();
            long newTail = currentTail + size;

            if (newTail - headAddr.get() > poolSize) {
                if (!evictOne()) {
                    return 0;
                }
                continue;
            }

            if (tailAddr.compareAndSet(currentTail, newTail)) {
                allocations.incrementAndGet();
                return currentTail;
            }
        }
    }

    public void deallocate(long address) {
        freeList.offer(address);
    }

    /**
     * Access with copy-on-access policy
     */
    public MiniPage access(long pageId) {
        long physicalAddr = mappingTable.getPhysicalAddress(pageId);
        if (physicalAddr == 0) {
            misses.incrementAndGet();
            return null;
        }

        hits.incrementAndGet();
        MiniPage page = memory.get(physicalAddr);

        if (page == null) {
            return null;
        }

        long head = headAddr.get();
        long secondChance = secondChanceAddr.get();

        if (physicalAddr >= head && physicalAddr < secondChance) {
            page = copyToTail(page);
        }

        return page;
    }

    public boolean put(long pageId, MiniPage page) {
        long physicalAddr = mappingTable.getPhysicalAddress(pageId);

        if (physicalAddr == 0) {
            physicalAddr = allocate(page.getCurrentSize());
            if (physicalAddr == 0) {
                return false;
            }
            mappingTable.updatePhysicalAddress(pageId, physicalAddr);
        }

        memory.put(physicalAddr, page);
        return true;
    }

    private MiniPage copyToTail(MiniPage page) {
        long newAddr = allocate(page.getCurrentSize());
        if (newAddr == 0) {
            return page;
        }

        mappingTable.updatePhysicalAddress(page.getPageId(), newAddr);
        memory.put(newAddr, page);

        return page;
    }

    /**
     * Evict one mini-page from head
     */
    private boolean evictOne() {
        long head = headAddr.get();
        long tail = tailAddr.get();

        if (head >= tail) {
            return false;
        }

        MiniPage page = memory.get(head);
        if (page == null) {
            headAddr.compareAndSet(head, head + 64);
            return true;
        }

        if (page.shouldMerge()) {
            mergeToDisk(page);
        }

        memory.remove(head);
        mappingTable.remove(page.getPageId());

        headAddr.compareAndSet(head, head + page.getCurrentSize());

        long newSecondChance = head + copyOnAccessThreshold;
        secondChanceAddr.set(Math.min(newSecondChance, tail));

        evictions.incrementAndGet();
        return true;
    }

    private void mergeToDisk(MiniPage page) {
        // Stub: In production, would write to disk using io_uring
        System.out.println("Merging to disk: " + page);
    }

    public MiniPage grow(long pageId) {
        mappingTable.lockWrite(pageId);
        try {
            MiniPage oldPage = access(pageId);
            if (oldPage == null) {
                return null;
            }

            MiniPage newPage = oldPage.grow();
            if (newPage == null) {
                return oldPage;
            }

            long newAddr = allocate(newPage.getCurrentSize());
            if (newAddr == 0) {
                return oldPage;
            }

            long oldAddr = mappingTable.getPhysicalAddress(pageId);
            mappingTable.updatePhysicalAddress(pageId, newAddr);
            memory.put(newAddr, newPage);

            memory.remove(oldAddr);
            deallocate(oldAddr);

            return newPage;
        } finally {
            mappingTable.unlockWrite(pageId);
        }
    }

    public MiniPage shrink(long pageId) {
        mappingTable.lockWrite(pageId);
        try {
            MiniPage oldPage = access(pageId);
            if (oldPage == null) {
                return null;
            }

            MiniPage newPage = oldPage.shrink();
            if (newPage == oldPage) {
                return oldPage;
            }

            long newAddr = allocate(newPage.getCurrentSize());
            if (newAddr == 0) {
                return oldPage;
            }

            long oldAddr = mappingTable.getPhysicalAddress(pageId);
            mappingTable.updatePhysicalAddress(pageId, newAddr);
            memory.put(newAddr, newPage);

            memory.remove(oldAddr);
            deallocate(oldAddr);

            return newPage;
        } finally {
            mappingTable.unlockWrite(pageId);
        }
    }

    public BufferPoolStats getStats() {
        return new BufferPoolStats(
                allocations.get(),
                evictions.get(),
                hits.get(),
                misses.get(),
                memory.size(),
                tailAddr.get() - headAddr.get(),
                poolSize);
    }

    public static class BufferPoolStats {
        public final long allocations;
        public final long evictions;
        public final long hits;
        public final long misses;
        public final int activeMiniPages;
        public final long usedMemory;
        public final long totalMemory;

        public BufferPoolStats(long allocations, long evictions, long hits,
                long misses, int activeMiniPages,
                long usedMemory, long totalMemory) {
            this.allocations = allocations;
            this.evictions = evictions;
            this.hits = hits;
            this.misses = misses;
            this.activeMiniPages = activeMiniPages;
            this.usedMemory = usedMemory;
            this.totalMemory = totalMemory;
        }

        public double getHitRate() {
            long total = hits + misses;
            return total > 0 ? (double) hits / total : 0.0;
        }

        public double getMemoryUtilization() {
            return (double) usedMemory / totalMemory;
        }

        @Override
        public String toString() {
            return String.format(
                    "BufferPoolStats[allocs=%d, evictions=%d, hit_rate=%.2f%%, " +
                            "mini_pages=%d, memory=%.2fMB/%.2fMB]",
                    allocations, evictions, getHitRate() * 100,
                    activeMiniPages, usedMemory / 1024.0 / 1024.0,
                    totalMemory / 1024.0 / 1024.0);
        }
    }
}
