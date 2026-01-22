package org.coderush;


import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Indirection table mapping logical page IDs to physical memory addresses.
 * 
 * WHY: Buffer pool pages move in memory due to growth, eviction, and compaction.
 * Without indirection, we'd need to update every reference when a page moves
 * (complex and error-prone). With a mapping table, page IDs remain constant
 * while physical addresses can change freely. Only the mapping table updates.
 * 
 * ANALOGY: Like virtual memory's page table:
 * - Virtual address (page ID) = What application uses
 * - Physical address (memory offset) = Where data actually lives
 * - Page table (mapping table) = Translation layer
 * 
 * HOW: Uses ConcurrentHashMap for thread-safe lookups:
 * - Key: Logical page ID (immutable, never changes)
 * - Value: Physical address (mutable, changes on relocations)
 * - Per-page locks: Coordinate concurrent grow/shrink operations
 * 
 * OPERATIONS:
 * 1. LOOKUP: getPhysicalAddress(pageId) → O(1) hash lookup
 * 2. UPDATE: updatePhysicalAddress(pageId, newAddr) → O(1) hash update
 * 3. LOCKING: Allows exclusive access during page modification
 * 
 * WHEN ADDRESS CHANGES:
 * - Page grows to next size tier (reallocation needed)
 * - Page shrinks (compaction)
 * - Page copied in copy-on-access region
 * - Page evicted and reloaded
 * 
 * LOCKING PROTOCOL:
 * - READ LOCK: Multiple concurrent accesses OK
 * - WRITE LOCK: Exclusive access during grow/shrink
 * - Purpose: Prevent read-while-relocating races
 * 
 * EXAMPLE SCENARIO:
 * ```
 * Initial: pageId=5 → physAddr=1000
 * Operation: Grow page (needs more space)
 * Steps:
 *   1. Lock write on pageId=5
 *   2. Allocate new space at physAddr=2000
 *   3. Copy data 1000→2000
 *   4. Update mapping: pageId=5 → physAddr=2000
 *   5. Deallocate old space at 1000
 *   6. Unlock write
 * Result: Page ID unchanged, location updated
 * ```
 * 
 * TRADE-OFFS:
 * - Pro: Pages can move without updating all references
 * - Pro: Simplifies buffer pool management
 * - Pro: O(1) address translation
 * - Pro: Fine-grained per-page locking
 * - Con: Extra indirection on every access
 * - Con: Memory overhead (8 bytes per page)
 * - Con: Lock contention on hot pages
 * 
 * PERFORMANCE:
 * - Lookup: O(1) ConcurrentHashMap get
 * - Update: O(1) ConcurrentHashMap put
 * - Space: 8 bytes per page + hash overhead
 * - Typical: Millions of lookups/sec with low contention
 * 
 * Thread-safety: Thread-safe using ConcurrentHashMap and per-page locks.
 */
public class MappingTable {

    private static class MappingEntry {
        private volatile long physicalAddress;
        private final ReadWriteLock lock;

        public MappingEntry(long physicalAddress) {
            this.physicalAddress = physicalAddress;
            this.lock = new ReentrantReadWriteLock();
        }

        public long getPhysicalAddress() {
            return physicalAddress;
        }

        public void setPhysicalAddress(long address) {
            this.physicalAddress = address;
        }

        public ReadWriteLock getLock() {
            return lock;
        }
    }

    private final ConcurrentHashMap<Long, MappingEntry> table;

    public MappingTable() {
        this.table = new ConcurrentHashMap<>();
    }

    public long getPhysicalAddress(long pageId) {
        MappingEntry entry = table.get(pageId);
        return entry != null ? entry.getPhysicalAddress() : 0;
    }

    public void updatePhysicalAddress(long pageId, long newAddress) {
        MappingEntry entry = table.computeIfAbsent(pageId,
                id -> new MappingEntry(newAddress));
        entry.setPhysicalAddress(newAddress);
    }

    public void lockRead(long pageId) {
        MappingEntry entry = table.get(pageId);
        if (entry != null) {
            entry.getLock().readLock().lock();
        }
    }

    public void unlockRead(long pageId) {
        MappingEntry entry = table.get(pageId);
        if (entry != null) {
            entry.getLock().readLock().unlock();
        }
    }

    public void lockWrite(long pageId) {
        MappingEntry entry = table.get(pageId);
        if (entry != null) {
            entry.getLock().writeLock().lock();
        }
    }

    public void unlockWrite(long pageId) {
        MappingEntry entry = table.get(pageId);
        if (entry != null) {
            entry.getLock().writeLock().unlock();
        }
    }

    public void remove(long pageId) {
        table.remove(pageId);
    }

    public int size() {
        return table.size();
    }
}
