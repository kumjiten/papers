package org.coderush;

/**
 * Immutable data container representing a single key-value record.
 * 
 * WHY: Need a simple, type-safe way to pass around key-value pairs with metadata.
 * Alternative approaches have issues:
 * - Returning arrays: No type safety, unclear semantics
 * - Using Map.Entry: Doesn't include RecordType
 * - Separate parameters: Too many method parameters
 * 
 * This class provides clean semantics: "This is a record with these properties."
 * 
 * HOW: Plain data class (POJO) with three immutable fields:
 * - key: Binary key data (byte array)
 * - value: Binary value data (byte array)  
 * - type: Record state (INSERT, CACHE, TOMBSTONE, PHANTOM)
 * 
 * IMMUTABILITY: All fields are final. Records never change after creation.
 * Benefits: Thread-safe, cacheable, predictable behavior.
 * 
 * USAGE PATTERNS:
 * 
 * 1. Reading from page:
 * ```java
 * Record rec = page.getRecordAt(index);
 * byte[] key = rec.key;
 * byte[] value = rec.value;
 * ```
 * 
 * 2. Iteration during split:
 * ```java
 * for (int i = 2; i < recordCount; i++) {
 *     Record rec = page.getRecordAt(i);
 *     newPage.insert(rec.key, rec.value, rec.type);
 * }
 * ```
 * 
 * 3. Range scan results:
 * ```java
 * Iterator<Record> scan = tree.scan(start, end);
 * while (scan.hasNext()) {
 *     Record rec = scan.next();
 *     process(rec.key, rec.value);
 * }
 * ```
 * 
 * MEMORY: Lightweight object (3 references + object header ≈ 32 bytes)
 * Short-lived: Created on-demand, garbage collected quickly
 * 
 * WHY NOT USE KVMetadata?
 * - KVMetadata: Compact metadata (8 bytes, no actual data)
 * - Record: Full data (keys and values, for operations)
 * - Different purposes: Metadata for storage, Record for operations
 * 
 * Thread-safety: Immutable, inherently thread-safe.
 */
public class Record {
    public final byte[] key;
    public final byte[] value;
    public final RecordType type;
    
    public Record(byte[] key, byte[] value, RecordType type) {
        this.key = key;
        this.value = value;
        this.type = type;
    }
}
