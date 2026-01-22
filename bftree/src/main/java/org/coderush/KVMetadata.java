package org.coderush;

/**
 * Ultra-compact record metadata packed into just 8 bytes using bit-fields.
 * 
 * WHY: Each record needs metadata (size, location, type). Naive approach:
 * - key_size: 4 bytes (int)
 * - value_size: 4 bytes (int)
 * - offset: 4 bytes (int)
 * - type: 4 bytes (enum)
 * - flags: 4 bytes (booleans)
 * - look_ahead: 2 bytes (short)
 * = 22 bytes per record!
 * 
 * For 100 records: 2,200 bytes wasted on metadata alone.
 * 
 * Solution: Pack everything into single 64-bit long using bit-fields.
 * Result: 8 bytes per record (63% reduction!)
 * 
 * HOW: Carefully allocate bits based on actual value ranges:
 * 
 * ```
 * 64-bit layout:
 * [63-48: look_ahead][47: ref][46: fence][45-44: type][43-28: offset][27-14: val_size][13-0: key_size]
 * 
 * Bits    Field        Max Value    Why This Size?
 * ----    ---------    ---------    --------------
 * 0-13    key_size     16,383       Keys rarely > 16KB
 * 14-27   value_size   16,383       Values rarely > 16KB
 * 28-43   offset       65,535       Max page size 4KB << 64KB
 * 44-45   type         3            Only 4 record types
 * 46      is_fence     1            Boolean flag
 * 47      ref_bit      1            LRU reference bit
 * 48-63   look_ahead   65,535       First 2 key bytes for fast compare
 * ```
 * 
 * BIT-PACKING TECHNIQUE:
 * Store: (value & mask) << shift
 * Load:  (packed >> shift) & mask
 * 
 * LOOK-AHEAD OPTIMIZATION:
 * Stores first 2 bytes of key in metadata. During binary search:
 * 1. Compare look-ahead bytes first (in metadata, already cached)
 * 2. Only if match, load full key from data region
 * Result: ~50% fewer key loads, better cache hit rate
 * 
 * REFERENCE BIT:
 * Used for LRU eviction. Set on access, cleared on scan.
 * Tracks "recently used" without expensive timestamps.
 * 
 * FENCE FLAG:
 * Marks first two records as fence keys (page boundaries).
 * Fast check without special-casing indices 0 and 1.
 * 
 * EXAMPLE:
 * ```
 * Key: "user_12345" (10 bytes)
 * Value: "{...}" (100 bytes)
 * Offset: 4000
 * Type: INSERT
 * 
 * Packed as:
 * key_size    = 10        (bits 0-13)
 * value_size  = 100       (bits 14-27)
 * offset      = 4000      (bits 28-43)
 * type        = 0         (bits 44-45, INSERT=0)
 * is_fence    = 0         (bit 46)
 * ref_bit     = 1         (bit 47, recently accessed)
 * look_ahead  = 0x7573    (bits 48-63, "us" in hex)
 * 
 * All in one 64-bit long!
 * ```
 * 
 * TRADE-OFFS:
 * - Pro: Only 8 bytes overhead (vs 22 bytes naive)
 * - Pro: Cache-friendly (fits in single cache line)
 * - Pro: Look-ahead optimization speeds searches
 * - Pro: Reference bit enables LRU without timestamps
 * - Con: Limited size ranges (14 bits = max 16KB)
 * - Con: Bit manipulation overhead (shift/mask ops)
 * - Con: Harder to debug (not human-readable)
 * 
 * PERFORMANCE:
 * - Space: 8 bytes per record (fixed)
 * - Access: O(1) bit shifts and masks (~2-3 CPU cycles)
 * - Look-ahead: Saves ~50% key loads in binary search
 * - Cache: Single 8-byte load vs multiple field loads
 * 
 * LIMITS:
 * - Max key size: 16,383 bytes (14 bits)
 * - Max value size: 16,383 bytes (14 bits)
 * - Max offset: 65,535 bytes (16 bits, page size is 4KB)
 * - Record types: 4 (2 bits sufficient)
 * 
 * Thread-safety: Not thread-safe. Page-level synchronization required.
 */
public class KVMetadata {
    private long packed;

    // Bit positions
    private static final int KEY_SIZE_SHIFT = 0;
    private static final int VALUE_SIZE_SHIFT = 14;
    private static final int OFFSET_SHIFT = 28;
    private static final int TYPE_SHIFT = 44;
    private static final int IS_FENCE_SHIFT = 46;
    private static final int REF_BIT_SHIFT = 47;
    private static final int LOOK_AHEAD_SHIFT = 48;

    // Bit masks
    private static final long KEY_SIZE_MASK = 0x3FFFL;      // 14 bits
    private static final long VALUE_SIZE_MASK = 0x3FFFL;    // 14 bits
    private static final long OFFSET_MASK = 0xFFFFL;        // 16 bits
    private static final long TYPE_MASK = 0x3L;             // 2 bits
    private static final long IS_FENCE_MASK = 0x1L;         // 1 bit
    private static final long REF_BIT_MASK = 0x1L;          // 1 bit
    private static final long LOOK_AHEAD_MASK = 0xFFFFL;    // 16 bits

    public KVMetadata(int keySize, int valueSize, int offset, RecordType type) {
        this.packed = 0;
        setKeySize(keySize);
        setValueSize(valueSize);
        setOffset(offset);
        setType(type);
    }

    // Create from packed long (for deserialization)
    public KVMetadata(long packed) {
        this.packed = packed;
    }

    public int getKeySize() {
        return (int) ((packed >>> KEY_SIZE_SHIFT) & KEY_SIZE_MASK);
    }

    public void setKeySize(int keySize) {
        packed = (packed & ~(KEY_SIZE_MASK << KEY_SIZE_SHIFT)) 
               | ((long) keySize & KEY_SIZE_MASK) << KEY_SIZE_SHIFT;
    }

    public int getValueSize() {
        return (int) ((packed >>> VALUE_SIZE_SHIFT) & VALUE_SIZE_MASK);
    }

    public void setValueSize(int valueSize) {
        packed = (packed & ~(VALUE_SIZE_MASK << VALUE_SIZE_SHIFT))
               | ((long) valueSize & VALUE_SIZE_MASK) << VALUE_SIZE_SHIFT;
    }

    public int getOffset() {
        return (int) ((packed >>> OFFSET_SHIFT) & OFFSET_MASK);
    }

    public void setOffset(int offset) {
        packed = (packed & ~(OFFSET_MASK << OFFSET_SHIFT))
               | ((long) offset & OFFSET_MASK) << OFFSET_SHIFT;
    }

    public RecordType getType() {
        int typeOrdinal = (int) ((packed >>> TYPE_SHIFT) & TYPE_MASK);
        return RecordType.values()[typeOrdinal];
    }

    public void setType(RecordType type) {
        packed = (packed & ~(TYPE_MASK << TYPE_SHIFT))
               | ((long) type.ordinal() & TYPE_MASK) << TYPE_SHIFT;
    }

    public boolean isFence() {
        return ((packed >>> IS_FENCE_SHIFT) & IS_FENCE_MASK) != 0;
    }

    public void setFence(boolean value) {
        if (value) {
            packed |= (IS_FENCE_MASK << IS_FENCE_SHIFT);
        } else {
            packed &= ~(IS_FENCE_MASK << IS_FENCE_SHIFT);
        }
    }

    public boolean getRefBit() {
        return ((packed >>> REF_BIT_SHIFT) & REF_BIT_MASK) != 0;
    }

    public void setRefBit(boolean value) {
        if (value) {
            packed |= (REF_BIT_MASK << REF_BIT_SHIFT);
        } else {
            packed &= ~(REF_BIT_MASK << REF_BIT_SHIFT);
        }
    }

    public short getLookAhead() {
        return (short) ((packed >>> LOOK_AHEAD_SHIFT) & LOOK_AHEAD_MASK);
    }

    public void setLookAhead(short value) {
        packed = (packed & ~(LOOK_AHEAD_MASK << LOOK_AHEAD_SHIFT))
               | ((long) value & LOOK_AHEAD_MASK) << LOOK_AHEAD_SHIFT;
    }

    public long getPacked() {
        return packed;
    }

    public static int size() {
        return 8; // Exactly 8 bytes
    }

    @Override
    public String toString() {
        return String.format("KVMeta[key=%d, val=%d, off=%d, type=%s, fence=%b, ref=%b, look=%04X]",
                getKeySize(), getValueSize(), getOffset(), getType(), 
                isFence(), getRefBit(), getLookAhead() & 0xFFFF);
    }
}
