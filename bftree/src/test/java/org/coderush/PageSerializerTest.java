package org.coderush;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Comprehensive tests for PageSerializer
 */
public class PageSerializerTest {
    
    @TempDir
    Path tempDir;
    
    @Test
    void testSerializeAndDeserialize() throws Exception {
        // Create a page with data (larger size to hold multiple records)
        MiniPage original = new MiniPage(1, 512); // 512 bytes to hold 3 records
        boolean insert1 = original.insert("key1".getBytes(), "value1".getBytes(), RecordType.INSERT);
        boolean insert2 = original.insert("key2".getBytes(), "value2".getBytes(), RecordType.INSERT);
        boolean insert3 = original.insert("key3".getBytes(), "value3".getBytes(), RecordType.INSERT);
        
        System.out.println("DEBUG SETUP: insert1=" + insert1 + ", insert2=" + insert2 + ", insert3=" + insert3);
        System.out.println("DEBUG SETUP: Original has " + original.getRecordCount() + " records");
        
        // Create temp file
        File tempFile = tempDir.resolve("test.dat").toFile();
        RandomAccessFile file = new RandomAccessFile(tempFile, "rw");
        
        try {
            // Serialize
            PageSerializer.serialize(original, file, 0);
            
            // Get actual serialized size  
            int serializedSize = PageSerializer.calculateSerializedSize(original);
            
            // Deserialize using ORIGINAL page size (not serialized size!)
            MiniPage deserialized = PageSerializer.deserialize(1, file, 0, original.getCurrentSize());
            
            // Verify
            assertNotNull(deserialized, "Deserialized page should not be null");
            assertEquals(original.getRecordCount(), deserialized.getRecordCount(), 
                        "Record count should match");
            
            // Debug: print what we actually have
            System.out.println("DEBUG: Original record count: " + original.getRecordCount());
            System.out.println("DEBUG: Deserialized record count: " + deserialized.getRecordCount());
            for (int i = 0; i < deserialized.getRecordCount() + 2; i++) {
                Record r = deserialized.getRecordAt(i);
                if (r != null) {
                    System.out.println("DEBUG: Record " + i + ": key=" + new String(r.key) + ", value=" + new String(r.value));
                }
            }
            
            // Verify data can be retrieved
            assertArrayEquals("value1".getBytes(), deserialized.get("key1".getBytes()),
                            "Should retrieve key1");
            assertArrayEquals("value2".getBytes(), deserialized.get("key2".getBytes()),
                            "Should retrieve key2");
            assertArrayEquals("value3".getBytes(), deserialized.get("key3".getBytes()),
                            "Should retrieve key3");
        } finally {
            file.close();
        }
    }
    
    @Test
    void testSerializeEmptyPage() throws Exception {
        MiniPage empty = new MiniPage(1);
        
        File tempFile = tempDir.resolve("empty.dat").toFile();
        RandomAccessFile file = new RandomAccessFile(tempFile, "rw");
        
        try {
            PageSerializer.serialize(empty, file, 0);
            MiniPage deserialized = PageSerializer.deserialize(1, file, 0, empty.getCurrentSize());
            
            assertNotNull(deserialized, "Should deserialize empty page");
            assertEquals(0, deserialized.getRecordCount(), "Should have no records");
        } finally {
            file.close();
        }
    }
    
    @Test
    void testSerializeWithTombstones() throws Exception {
        MiniPage page = new MiniPage(1);
        page.insert("key1".getBytes(), "value1".getBytes(), RecordType.INSERT);
        page.insert("key2".getBytes(), new byte[0], RecordType.TOMBSTONE);
        page.insert("key3".getBytes(), "value3".getBytes(), RecordType.INSERT);
        
        File tempFile = tempDir.resolve("tombstones.dat").toFile();
        RandomAccessFile file = new RandomAccessFile(tempFile, "rw");
        
        try {
            PageSerializer.serialize(page, file, 0);
            MiniPage deserialized = PageSerializer.deserialize(1, file, 0, page.getCurrentSize());
            
            assertNotNull(deserialized, "Should deserialize page with tombstones");
            assertEquals(page.getRecordCount(), deserialized.getRecordCount(),
                        "Record count should include tombstones");
        } finally {
            file.close();
        }
    }
    
    @Test
    void testCalculateSerializedSize() {
        MiniPage page = new MiniPage(1);
        page.insert("key1".getBytes(), "value1".getBytes(), RecordType.INSERT);
        page.insert("key2".getBytes(), "value2".getBytes(), RecordType.INSERT);
        
        int size = PageSerializer.calculateSerializedSize(page);
        
        assertTrue(size > 0, "Serialized size should be positive");
        assertTrue(size <= page.getCurrentSize(), "Serialized size should not exceed page size");
        
        // Size should include: NodeMeta (12) + prefix len (2) + record count (2) + records
        int minSize = NodeMeta.SIZE + 2 + 2;
        assertTrue(size >= minSize, "Size should be at least " + minSize);
    }
    
    @Test
    void testCalculateSizeEmptyPage() {
        MiniPage empty = new MiniPage(1);
        
        int size = PageSerializer.calculateSerializedSize(empty);
        
        // Empty page should have: NodeMeta (12) + prefix len (2) + record count (2) = 16 bytes
        assertTrue(size >= 16, "Empty page should have minimum size");
    }
    
    @Test
    void testSerializeMultiplePages() throws Exception {
        File tempFile = tempDir.resolve("multiple.dat").toFile();
        RandomAccessFile file = new RandomAccessFile(tempFile, "rw");
        
        try {
            // Create and serialize multiple pages at different offsets
            MiniPage page1 = new MiniPage(1);
            page1.insert("page1_key".getBytes(), "page1_value".getBytes(), RecordType.INSERT);
            
            MiniPage page2 = new MiniPage(2);
            page2.insert("page2_key".getBytes(), "page2_value".getBytes(), RecordType.INSERT);
            
            // Serialize at different offsets
            long offset1 = 0;
            long offset2 = 1024;
            
            PageSerializer.serialize(page1, file, offset1);
            PageSerializer.serialize(page2, file, offset2);
            
            // Deserialize and verify
            MiniPage read1 = PageSerializer.deserialize(1, file, offset1, page1.getCurrentSize());
            MiniPage read2 = PageSerializer.deserialize(2, file, offset2, page2.getCurrentSize());
            
            assertArrayEquals("page1_value".getBytes(), read1.get("page1_key".getBytes()));
            assertArrayEquals("page2_value".getBytes(), read2.get("page2_key".getBytes()));
        } finally {
            file.close();
        }
    }
    
    @Test
    void testSerializeLargePage() throws Exception {
        MiniPage large = new MiniPage(1, 4096); // Max size
        
        // Fill with data
        for (int i = 0; i < 50; i++) {
            String key = "key" + i;
            String value = "value" + i;
            if (!large.insert(key.getBytes(), value.getBytes(), RecordType.INSERT)) {
                break; // Page full
            }
        }
        
        File tempFile = tempDir.resolve("large.dat").toFile();
        RandomAccessFile file = new RandomAccessFile(tempFile, "rw");
        
        try {
            PageSerializer.serialize(large, file, 0);
            MiniPage deserialized = PageSerializer.deserialize(1, file, 0, large.getCurrentSize());
            
            assertNotNull(deserialized, "Should deserialize large page");
            assertTrue(deserialized.getRecordCount() > 0, "Should have records");
        } finally {
            file.close();
        }
    }
    
    @Test
    void testRoundTripPreservesData() throws Exception {
        MiniPage original = new MiniPage(1, 512); // Larger size for 3 records
        
        // Add various types of data
        original.insert("short".getBytes(), "v".getBytes(), RecordType.INSERT);
        original.insert("medium_key".getBytes(), "medium_value".getBytes(), RecordType.INSERT);
        original.insert("very_long_key_name".getBytes(), 
                       "very_long_value_content_here".getBytes(), RecordType.INSERT);
        
        File tempFile = tempDir.resolve("roundtrip.dat").toFile();
        RandomAccessFile file = new RandomAccessFile(tempFile, "rw");
        
        try {
            // Serialize and deserialize
            PageSerializer.serialize(original, file, 0);
            int serializedSize = PageSerializer.calculateSerializedSize(original);
            MiniPage recovered = PageSerializer.deserialize(1, file, 0, original.getCurrentSize());
            
            // Verify all data preserved
            assertArrayEquals("v".getBytes(), recovered.get("short".getBytes()));
            assertArrayEquals("medium_value".getBytes(), recovered.get("medium_key".getBytes()));
            assertArrayEquals("very_long_value_content_here".getBytes(), 
                            recovered.get("very_long_key_name".getBytes()));
        } finally {
            file.close();
        }
    }
    
    @Test
    void testSerializeWithBinaryData() throws Exception {
        MiniPage page = new MiniPage(1);
        
        // Binary keys and values
        byte[] binaryKey = {0x00, 0x01, 0x02, 0x03};
        byte[] binaryValue = {(byte)0xFF, (byte)0xFE, (byte)0xFD};
        
        page.insert(binaryKey, binaryValue, RecordType.INSERT);
        
        File tempFile = tempDir.resolve("binary.dat").toFile();
        RandomAccessFile file = new RandomAccessFile(tempFile, "rw");
        
        try {
            PageSerializer.serialize(page, file, 0);
            MiniPage deserialized = PageSerializer.deserialize(1, file, 0, page.getCurrentSize());
            
            byte[] recovered = deserialized.get(binaryKey);
            assertArrayEquals(binaryValue, recovered, "Binary data should be preserved");
        } finally {
            file.close();
        }
    }
    
    @Test
    void testSerializeDifferentRecordTypes() throws Exception {
        MiniPage page = new MiniPage(1);
        
        page.insert("insert_key".getBytes(), "value".getBytes(), RecordType.INSERT);
        page.insert("cache_key".getBytes(), "value".getBytes(), RecordType.CACHE);
        page.insert("tomb_key".getBytes(), new byte[0], RecordType.TOMBSTONE);
        page.insert("phantom_key".getBytes(), new byte[0], RecordType.PHANTOM);
        
        File tempFile = tempDir.resolve("types.dat").toFile();
        RandomAccessFile file = new RandomAccessFile(tempFile, "rw");
        
        try {
            PageSerializer.serialize(page, file, 0);
            MiniPage deserialized = PageSerializer.deserialize(1, file, 0, page.getCurrentSize());
            
            assertNotNull(deserialized, "Should deserialize all record types");
            assertEquals(page.getRecordCount(), deserialized.getRecordCount(),
                        "Should preserve all record types");
        } finally {
            file.close();
        }
    }
    
    @Test
    void testCheckpointReturnsZero() throws Exception {
        CircularBufferPool pool = new CircularBufferPool(1024 * 1024);
        File tempFile = tempDir.resolve("checkpoint.dat").toFile();
        RandomAccessFile file = new RandomAccessFile(tempFile, "rw");
        
        try {
            int count = PageSerializer.checkpoint(pool, file);
            // Currently returns 0 as it's a placeholder
            assertEquals(0, count, "Placeholder checkpoint should return 0");
        } finally {
            file.close();
        }
    }
}
