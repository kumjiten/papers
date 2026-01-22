package org.coderush;

import java.nio.ByteBuffer;

/**
 * Compact 12-byte page header containing essential metadata.
 * 
 * WHY: Every page needs basic metadata to interpret its contents:
 * - Size: Know how much memory allocated (variable-sized pages)
 * - Type: Distinguish leaf/inner/mini pages (different layouts)
 * - Count: Number of records (for iteration/search bounds)
 * - Split flag: Hint for when page needs splitting
 * 
 * 12 bytes is carefully chosen:
 * - Small enough: Minimal overhead (0.3% of 4KB page)
 * - Aligned: Fits cache line, no straddling
 * - Fixed: Simplifies parsing (always at offset 0)
 * 
 * HOW: Fixed-size binary structure at start of every page:
 * ```
 * Offset  Size  Field         Purpose
 * ------  ----  ------------  ----------------------------------
 * 0-1     2B    node_size     Page capacity (64-4096 bytes)
 * 2       1B    page_type     LEAF(0) | INNER(1) | MINI(2)
 * 3       1B    split_flag    Needs split? (0=no, 1=yes)
 * 4-5     2B    value_count   Number of records in page
 * 6-11    6B    reserved      Future use (alignment, checksums)
 * ```
 * 
 * FIELD DETAILS:
 * 
 * 1. NODE_SIZE (2 bytes, unsigned short):
 *    - Current capacity of page
 *    - Ranges: 64, 128, 256, 512, 1024, 2048, 4096
 *    - Used by: Buffer pool for allocation/growth
 *    - WHY: Variable-sized pages need size tracking
 * 
 * 2. PAGE_TYPE (1 byte):
 *    - LEAF(0): 4KB fixed, on disk (legacy/future)
 *    - INNER(1): 4KB fixed, always in memory
 *    - MINI(2): Variable size (64-4KB), in buffer pool
 *    - WHY: Different types have different layouts/handling
 * 
 * 3. SPLIT_FLAG (1 byte boolean):
 *    - Hint that page is full or nearly full
 *    - Not authoritative (check actual space)
 *    - Optimization: Avoid trying inserts on full pages
 *    - WHY: Fast full-page check without scanning
 * 
 * 4. VALUE_COUNT (2 bytes, unsigned short):
 *    - Number of records currently in page
 *    - Max ~200-500 depending on key/value sizes
 *    - Used for: Binary search bounds, iteration
 *    - WHY: O(1) record count, no scanning needed
 * 
 * 5. RESERVED (6 bytes):
 *    - Future: Checksums (CRC32)
 *    - Future: LSN for logging
 *    - Future: Compression flag
 *    - Alignment to 8-byte boundary
 * 
 * SERIALIZATION:
 * - Stored at offset 0 of every page
 * - Binary format (not human-readable)
 * - Little-endian byte order
 * - Zero-copy: Direct ByteBuffer access
 * 
 * USAGE PATTERN:
 * ```java
 * // On page creation:
 * NodeMeta meta = new NodeMeta(256, PageType.MINI);
 * meta.writeTo(buffer, 0);
 * 
 * // On page load:
 * NodeMeta meta = NodeMeta.readFrom(buffer, 0);
 * int size = meta.getNodeSize();
 * ```
 * 
 * TRADE-OFFS:
 * - Pro: Compact (only 12 bytes overhead)
 * - Pro: Fast access (fixed offset, no parsing)
 * - Pro: Extensible (6 reserved bytes)
 * - Con: Limited range (max 65535 for counts)
 * - Con: No error detection (no checksum yet)
 * 
 * Thread-safety: Not thread-safe. Page-level synchronization required.
 */
public class NodeMeta {
    public static final int SIZE = 12; // 12 bytes total
    
    public enum PageType {
        LEAF(0),
        INNER(1),
        MINI(2);
        
        private final byte value;
        
        PageType(int value) {
            this.value = (byte) value;
        }
        
        public byte getValue() {
            return value;
        }
        
        public static PageType fromByte(byte b) {
            switch (b) {
                case 0: return LEAF;
                case 1: return INNER;
                case 2: return MINI;
                default: throw new IllegalArgumentException("Invalid page type: " + b);
            }
        }
    }
    
    private short nodeSize;
    private PageType pageType;
    private boolean splitFlag;
    private short valueCount;
    
    public NodeMeta(int nodeSize, PageType pageType) {
        this.nodeSize = (short) nodeSize;
        this.pageType = pageType;
        this.splitFlag = false;
        this.valueCount = 0;
    }
    
    public int getNodeSize() {
        return nodeSize & 0xFFFF;
    }
    
    public void setNodeSize(int size) {
        this.nodeSize = (short) size;
    }
    
    public PageType getPageType() {
        return pageType;
    }
    
    public boolean isSplitFlag() {
        return splitFlag;
    }
    
    public void setSplitFlag(boolean flag) {
        this.splitFlag = flag;
    }
    
    public int getValueCount() {
        return valueCount & 0xFFFF;
    }
    
    public void setValueCount(int count) {
        this.valueCount = (short) count;
    }
    
    public void incrementValueCount() {
        this.valueCount++;
    }
    
    public void decrementValueCount() {
        this.valueCount--;
    }
    
    /**
     * Serialize to ByteBuffer
     */
    public void writeTo(ByteBuffer buffer, int position) {
        buffer.putShort(position, nodeSize);
        buffer.put(position + 2, pageType.getValue());
        buffer.put(position + 3, (byte) (splitFlag ? 1 : 0));
        buffer.putShort(position + 4, valueCount);
        // Bytes 6-11 are reserved (zeros)
        for (int i = 6; i < SIZE; i++) {
            buffer.put(position + i, (byte) 0);
        }
    }
    
    /**
     * Deserialize from ByteBuffer
     */
    public static NodeMeta readFrom(ByteBuffer buffer, int position) {
        short nodeSize = buffer.getShort(position);
        PageType pageType = PageType.fromByte(buffer.get(position + 2));
        boolean splitFlag = buffer.get(position + 3) != 0;
        short valueCount = buffer.getShort(position + 4);
        
        NodeMeta meta = new NodeMeta(nodeSize & 0xFFFF, pageType);
        meta.setSplitFlag(splitFlag);
        meta.setValueCount(valueCount & 0xFFFF);
        
        return meta;
    }
    
    @Override
    public String toString() {
        return String.format("NodeMeta[size=%d, type=%s, split=%b, count=%d]",
                getNodeSize(), pageType, splitFlag, getValueCount());
    }
}
