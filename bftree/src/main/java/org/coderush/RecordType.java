package org.coderush;

/**
 * Record state classification tracking lifecycle and persistence status.
 * 
 * WHY: In a buffer pool with async writes, records have different states:
 * - Some are new (need to be written to disk)
 * - Some are cached (already on disk, clean)
 * - Some are deleted (need deletion marker on disk)
 * - Some are placeholders (optimization for negative lookups)
 * 
 * Without type tracking, we wouldn't know:
 * 1. Which records need flushing to disk (dirty)
 * 2. Which records actually exist (vs deleted)
 * 3. Which records are tombstones (need special handling)
 * 
 * HOW: Two orthogonal boolean flags define 4 states:
 * - DIRTY: Has this record been modified since last disk write?
 * - EXISTS: Does this record logically exist (or is it deleted)?
 * 
 * STATE MACHINE:
 * ```
 * INSERT (dirty, exists) → Cache hit → CACHE (clean, exists)
 *    ↓ delete
 * TOMBSTONE (dirty, !exists) → Written → PHANTOM (clean, !exists)
 * ```
 * 
 * TYPE DEFINITIONS:
 * 
 * 1. INSERT (dirty=true, exists=true):
 *    - New or updated record
 *    - Not yet on disk (or disk version is stale)
 *    - MUST be written during next checkpoint
 *    - Most common for write-heavy workloads
 * 
 * 2. CACHE (dirty=false, exists=true):
 *    - Record loaded from disk and unmodified
 *    - Disk version is current (no write needed)
 *    - Can be evicted without write (clean eviction)
 *    - Most common for read-heavy workloads
 * 
 * 3. TOMBSTONE (dirty=true, exists=false):
 *    - Record was deleted
 *    - Deletion not yet on disk
 *    - MUST write tombstone marker to disk
 *    - Prevents phantom reads after restart
 *    - Cleaned up during page merges
 * 
 * 4. PHANTOM (dirty=false, exists=false):
 *    - Negative lookup result cached
 *    - Optimization: Remember "key not found"
 *    - Avoids repeated disk seeks for non-existent keys
 *    - Rare in practice
 * 
 * STATE TRANSITIONS:
 * ```
 * INSERT → update → INSERT (stays dirty)
 * INSERT → checkpoint → CACHE (becomes clean)
 * CACHE → update → INSERT (becomes dirty)
 * CACHE → delete → TOMBSTONE (becomes dirty)
 * INSERT → delete → TOMBSTONE (stays dirty)
 * TOMBSTONE → checkpoint → PHANTOM (becomes clean)
 * ```
 * 
 * USAGE IN CHECKPOINTING:
 * - Scan all pages
 * - Write INSERT records (new data)
 * - Write TOMBSTONE records (deletions)
 * - Skip CACHE records (already on disk)
 * - Skip PHANTOM records (no data)
 * 
 * TRADE-OFFS:
 * - Pro: Minimal checkpoint I/O (only dirty records)
 * - Pro: Clean evictions (CACHE records don't need writes)
 * - Pro: Tombstones prevent phantom reads
 * - Con: 1 byte per record for type storage
 * - Con: Tombstones consume space until merge
 * 
 * Thread-safety: Immutable enum, thread-safe.
 */
public enum RecordType {
    INSERT(true, true),
    CACHE(false, true),
    TOMBSTONE(true, false),
    PHANTOM(false, false);

    private final boolean dirty;
    private final boolean exists;

    RecordType(boolean dirty, boolean exists) {
        this.dirty = dirty;
        this.exists = exists;
    }

    public boolean isDirty() {
        return dirty;
    }

    public boolean exists() {
        return exists;
    }
}
