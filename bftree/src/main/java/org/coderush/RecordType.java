package org.coderush;

/**
 * Record types as defined in Bf-Tree paper (Table 1)
 * - INSERT: dirty=true, exists=true (new record, must write to disk)
 * - CACHE: dirty=false, exists=true (hot record from disk)
 * - TOMBSTONE: dirty=true, exists=false (deleted record)
 * - PHANTOM: dirty=false, exists=false (negative lookup result)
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
