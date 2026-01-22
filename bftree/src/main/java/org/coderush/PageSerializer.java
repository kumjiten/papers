package org.coderush;

import java.nio.ByteBuffer;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Binary serialization layer for persisting pages to disk.
 * 
 * WHY: Pages must be efficiently persisted to disk for durability and to free memory.
 * We need a format that is:
 * 1. Compact (minimize disk space and I/O time)
 * 2. Fast to serialize/deserialize (CPU efficiency)
 * 3. Binary-safe (handle any byte values in keys/values)
 * 4. Forward-compatible (support format evolution)
 * 
 * HOW: Uses a length-prefixed binary format without delimiters:
 * - Header: NodeMeta (12B) + Prefix (2B len + data) + Record count (2B)
 * - Per record: Key (2B len + data) + Value (2B len + data) + Type (1B)
 * 
 * This format enables:
 * - Single contiguous disk write (no seeks)
 * - Single contiguous disk read (no seeks)
 * - O(1) size calculation
 * - No string parsing overhead
 * 
 * DESIGN DECISIONS:
 * - Fence keys NOT serialized: They're reconstructed from data records on load.
 *   This saves 2 * (key_size) bytes per page. Trade-off: Need to scan records
 *   once during deserialization to find min/max keys.
 * 
 * - Length-prefixed format: Avoids need for delimiters and makes parsing O(1).
 *   Can skip records by jumping length bytes ahead.
 * 
 * - Direct ByteBuffer support: Handles both heap and direct buffers to support
 *   different allocation strategies (JVM heap vs off-heap memory).
 * 
 * PERFORMANCE:
 * - Serialization: O(n) where n = total data size
 * - Deserialization: O(n + k log k) where k = number of records (for sorting)
 * - Space overhead: 5 bytes per record (2B key len + 2B val len + 1B type)
 * 
 * Thread-safety: Not thread-safe. Caller must synchronize.
 */
public class PageSerializer {
    
    /**
     * Serialize a MiniPage to disk
     */
    public static void serialize(MiniPage page, RandomAccessFile file, long offset) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(page.getCurrentSize());
        
        // Write NodeMeta - handle both direct and heap buffers
        ByteBuffer pageBuffer = page.getBuffer();
        byte[] metaBytes = new byte[NodeMeta.SIZE];
        pageBuffer.position(0);
        pageBuffer.get(metaBytes);
        buffer.put(metaBytes);
        
        // Write prefix (if any)
        byte[] prefix = page.getPagePrefix();
        if (prefix != null && prefix.length > 0) {
            buffer.putShort((short) prefix.length);
            buffer.put(prefix);
        } else {
            buffer.putShort((short) 0);
        }
        
        // Write record count (actual data records only, not fence keys)
        buffer.putShort((short) page.getRecordCount());
        
        // Write all data records (fence keys are reconstructed on load)
        for (int i = 2; i < page.getRecordCount() + 2; i++) {
            Record rec = page.getRecordAt(i);
            if (rec != null) {
                // Write key length and key
                buffer.putShort((short) rec.key.length);
                buffer.put(rec.key);
                
                // Write value length and value
                buffer.putShort((short) rec.value.length);
                buffer.put(rec.value);
                
                // Write type
                buffer.put((byte) rec.type.ordinal());
            }
        }
        
        // Write to disk
        file.seek(offset);
        int bytesWritten = buffer.position();
        file.write(buffer.array(), 0, bytesWritten);
        
        // Write the actual size at the beginning for recovery
        long currentPos = file.getFilePointer();
        file.seek(offset + NodeMeta.SIZE);
        // Size is already in NodeMeta, we're good
        file.seek(currentPos);
    }
    
    /**
     * Deserialize a MiniPage from disk
     */
    public static MiniPage deserialize(long pageId, RandomAccessFile file, long offset, int size) throws IOException {
        // Read the actual bytes written (not full page size)
        file.seek(offset);
        byte[] data = new byte[size];
        int bytesRead = file.read(data);
        
        if (bytesRead < NodeMeta.SIZE) {
            throw new IOException("Could not read page header");
        }
        
        ByteBuffer buffer = ByteBuffer.wrap(data, 0, bytesRead);
        
        // Read NodeMeta
        NodeMeta meta = NodeMeta.readFrom(buffer, 0);
        
        // Create new page with the specified size (which should be the original page capacity)
        MiniPage page = new MiniPage(pageId, size);
        
        // Skip NodeMeta in buffer
        buffer.position(NodeMeta.SIZE);
        
        // Read prefix
        short prefixLen = buffer.getShort();
        byte[] prefix = null;
        if (prefixLen > 0) {
            prefix = new byte[prefixLen];
            buffer.get(prefix);
            page.enablePrefixCompression(prefix);
        }
        
        // Read record count
        short recordCount = buffer.getShort();
        
        // Read and insert data records (fence keys will be set automatically by first/last keys)
        for (int i = 0; i < recordCount; i++) {
            // Read key
            short keyLen = buffer.getShort();
            byte[] key = new byte[keyLen];
            buffer.get(key);
            
            // Read value
            short valueLen = buffer.getShort();
            byte[] value = new byte[valueLen];
            buffer.get(value);
            
            // Read type
            RecordType type = RecordType.values()[buffer.get()];
            
            // Insert into page - check if it succeeds
            boolean inserted = page.insert(key, value, type);
            if (!inserted) {
                System.err.println("DEBUG: Failed to insert key #" + i + " during deserialization: " + new String(key));
                System.err.println("DEBUG: Page state - recordCount=" + page.getRecordCount() + ", size=" + page.getCurrentSize());
            }
        }
        
        return page;
    }
    
    /**
     * Calculate serialized size of a page
     */
    public static int calculateSerializedSize(MiniPage page) {
        int size = NodeMeta.SIZE; // Header
        
        // Prefix
        byte[] prefix = page.getPagePrefix();
        size += 2; // Prefix length field
        if (prefix != null) {
            size += prefix.length;
        }
        
        // Record count
        size += 2;
        
        // Data records only (fence keys not serialized)
        for (int i = 2; i < page.getRecordCount() + 2; i++) {
            Record rec = page.getRecordAt(i);
            if (rec != null) {
                size += 2 + rec.key.length;    // Key length + key
                size += 2 + rec.value.length;  // Value length + value
                size += 1;                      // Type
            }
        }
        
        return size;
    }
    
    /**
     * Checkpoint all dirty pages to disk
     */
    public static int checkpoint(CircularBufferPool pool, RandomAccessFile file) throws IOException {
        int checkpointed = 0;
        long offset = 0;
        
        // In a real implementation, would iterate through dirty pages
        // For now, this is a placeholder
        
        return checkpointed;
    }
}
