package org.coderush;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Contiguous circular buffer with 3-region eviction policy.
 * 
 * WHY: Traditional buffer pools suffer from memory fragmentation and cache misses.
 * By using a single contiguous buffer, we achieve better CPU cache locality and
 * eliminate external fragmentation. The 3-region policy balances update performance
 * with space reclamation.
 * 
 * HOW: The buffer is logically divided into three regions based on access patterns:
 * 1. In-Place Region (0-90%): Hot pages that are frequently accessed get zero-copy
 *    updates. Since they're accessed often, the cost of in-place modification is
 *    amortized over many accesses.
 * 2. Copy-on-Access Region (90-100%): Warm pages that might be evicted soon. Updates
 *    trigger reallocation to avoid wasting effort on pages that may be evicted.
 * 3. Evictable Region: Circular eviction pointer tracks which pages to evict when
 *    space is needed. This provides FIFO semantics for eviction.
 * 
 * TRADE-OFFS:
 * - Pro: Excellent cache locality from contiguous allocation
 * - Pro: Zero-copy updates for hot data (90% of buffer)
 * - Con: Copy overhead for warm data (10% of buffer)
 * - Con: Fixed buffer size requires careful capacity planning
 * 
 * Thread-safety: Uses CAS operations and synchronized blocks for concurrent access.
 */
public class ContiguousCircularBuffer {
    
    // Pool size and regions
    private final long poolSize;
    private final ByteBuffer buffer;
    
    // 3-region thresholds (as per paper)
    private final long inPlaceThreshold;    // 90% of pool
    private final long copyOnAccessStart;   // Start of copy-on-access region
    
    // Allocation tracking
    private final AtomicLong allocPointer;  // Current allocation position
    private final AtomicLong evictPointer;  // Current eviction position
    
    // Page tracking (pageId -> offset in buffer)
    private final ConcurrentHashMap<Long, Long> pageOffsets;
    private final ConcurrentHashMap<Long, Integer> pageSizes;
    
    // Statistics
    private final AtomicLong allocations;
    private final AtomicLong evictions;
    private final AtomicLong inPlaceUpdates;
    private final AtomicLong copyOnAccessOps;
    
    public ContiguousCircularBuffer(long poolSizeBytes) {
        this.poolSize = poolSizeBytes;
        this.buffer = ByteBuffer.allocateDirect((int) poolSizeBytes);
        
        // Calculate region boundaries (90/10 split)
        this.inPlaceThreshold = (long) (poolSize * 0.90);
        this.copyOnAccessStart = inPlaceThreshold;
        
        this.allocPointer = new AtomicLong(0);
        this.evictPointer = new AtomicLong(0);
        
        this.pageOffsets = new ConcurrentHashMap<>();
        this.pageSizes = new ConcurrentHashMap<>();
        
        this.allocations = new AtomicLong(0);
        this.evictions = new AtomicLong(0);
        this.inPlaceUpdates = new AtomicLong(0);
        this.copyOnAccessOps = new AtomicLong(0);
    }
    
    /**
     * Allocate space for a page in the buffer
     * 
     * @param pageId Page identifier
     * @param size Size to allocate
     * @return Offset in buffer, or -1 if allocation failed
     */
    public long allocate(long pageId, int size) {
        // Check if page already exists
        if (pageOffsets.containsKey(pageId)) {
            return pageOffsets.get(pageId);
        }
        
        while (true) {
            long current = allocPointer.get();
            long next = current + size;
            
            // Check if we need to wrap around
            if (next > poolSize) {
                // Wrap to beginning
                if (allocPointer.compareAndSet(current, size)) {
                    pageOffsets.put(pageId, 0L);
                    pageSizes.put(pageId, size);
                    allocations.incrementAndGet();
                    return 0;
                }
            } else {
                // Normal allocation
                if (allocPointer.compareAndSet(current, next)) {
                    pageOffsets.put(pageId, current);
                    pageSizes.put(pageId, size);
                    allocations.incrementAndGet();
                    return current;
                }
            }
        }
    }
    
    /**
     * Write page data to buffer
     */
    public boolean write(long pageId, ByteBuffer data) {
        Long offset = pageOffsets.get(pageId);
        if (offset == null) {
            // Allocate space first
            offset = allocate(pageId, data.remaining());
            if (offset < 0) {
                return false;
            }
        }
        
        // Determine region
        if (offset < inPlaceThreshold) {
            // In-place region: write directly
            synchronized (buffer) {
                buffer.position((int) (long) offset);
                buffer.put(data);
            }
            inPlaceUpdates.incrementAndGet();
        } else {
            // Copy-on-access region: allocate new space and copy
            int size = data.remaining();
            long newOffset = allocate(pageId, size);
            if (newOffset < 0) {
                return false;
            }
            
            synchronized (buffer) {
                buffer.position((int) newOffset);
                buffer.put(data);
            }
            copyOnAccessOps.incrementAndGet();
        }
        
        return true;
    }
    
    /**
     * Read page data from buffer
     */
    public ByteBuffer read(long pageId) {
        Long offset = pageOffsets.get(pageId);
        Integer size = pageSizes.get(pageId);
        
        if (offset == null || size == null) {
            return null;
        }
        
        byte[] data = new byte[size];
        synchronized (buffer) {
            buffer.position((int) (long) offset);
            buffer.get(data);
        }
        
        return ByteBuffer.wrap(data);
    }
    
    /**
     * Evict a page to make space
     */
    public boolean evict(long pageId) {
        Long offset = pageOffsets.remove(pageId);
        Integer size = pageSizes.remove(pageId);
        
        if (offset != null && size != null) {
            evictions.incrementAndGet();
            
            // Advance evict pointer
            evictPointer.addAndGet(size);
            
            return true;
        }
        
        return false;
    }
    
    /**
     * Get utilization percentage
     */
    public double getUtilization() {
        long allocated = allocPointer.get();
        return (double) allocated / poolSize * 100.0;
    }
    
    /**
     * Get statistics
     */
    public BufferStats getStats() {
        return new BufferStats(
            allocations.get(),
            evictions.get(),
            inPlaceUpdates.get(),
            copyOnAccessOps.get(),
            pageOffsets.size(),
            getUtilization()
        );
    }
    
    /**
     * Check if page exists
     */
    public boolean contains(long pageId) {
        return pageOffsets.containsKey(pageId);
    }
    
    /**
     * Get number of pages in buffer
     */
    public int getPageCount() {
        return pageOffsets.size();
    }
    
    /**
     * Statistics holder
     */
    public static class BufferStats {
        public final long allocations;
        public final long evictions;
        public final long inPlaceUpdates;
        public final long copyOnAccessOps;
        public final int activePages;
        public final double utilization;
        
        public BufferStats(long allocations, long evictions, 
                          long inPlaceUpdates, long copyOnAccessOps,
                          int activePages, double utilization) {
            this.allocations = allocations;
            this.evictions = evictions;
            this.inPlaceUpdates = inPlaceUpdates;
            this.copyOnAccessOps = copyOnAccessOps;
            this.activePages = activePages;
            this.utilization = utilization;
        }
        
        @Override
        public String toString() {
            return String.format(
                "BufferStats[allocs=%d, evictions=%d, in-place=%d, copy-on-access=%d, pages=%d, util=%.2f%%]",
                allocations, evictions, inPlaceUpdates, copyOnAccessOps, activePages, utilization
            );
        }
    }
}
