package org.coderush;

/**
 * Compact 8-byte metadata structure for each record
 * Layout:
 * - key_size: 14 bits (max 16KB keys)
 * - value_size: 14 bits (max 16KB values)
 * - offset: 16 bits (offset within page)
 * - type: 2 bits (RecordType)
 * - is_fence: 1 bit (fence key marker)
 * - ref_bit: 1 bit (for LRU approximation)
 * - look_ahead: 16 bits (first 2 bytes of key for fast comparison)
 */
public class KVMetadata {
    private static final int KEY_SIZE_MASK = 0x3FFF; // 14 bits
    private static final int VALUE_SIZE_MASK = 0x3FFF; // 14 bits
    private static final int OFFSET_MASK = 0xFFFF; // 16 bits

    private short keySize;
    private short valueSize;
    private short offset;
    private RecordType type;
    private boolean isFence;
    private boolean refBit;
    private short lookAhead;

    public KVMetadata(int keySize, int valueSize, int offset, RecordType type) {
        this.keySize = (short) (keySize & KEY_SIZE_MASK);
        this.valueSize = (short) (valueSize & VALUE_SIZE_MASK);
        this.offset = (short) (offset & OFFSET_MASK);
        this.type = type;
        this.isFence = false;
        this.refBit = false;
        this.lookAhead = 0;
    }

    public int getKeySize() {
        return keySize & 0xFFFF;
    }

    public int getValueSize() {
        return valueSize & 0xFFFF;
    }

    public int getOffset() {
        return offset & 0xFFFF;
    }

    public RecordType getType() {
        return type;
    }

    public boolean isFence() {
        return isFence;
    }

    public boolean getRefBit() {
        return refBit;
    }

    public short getLookAhead() {
        return lookAhead;
    }

    public void setRefBit(boolean value) {
        this.refBit = value;
    }

    public void setLookAhead(short value) {
        this.lookAhead = value;
    }

    public void setFence(boolean value) {
        this.isFence = value;
    }

    public static int size() {
        return 8; // 8 bytes packed
    }
}
