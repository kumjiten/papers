package org.coderush;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for BfTree
 */
public class BfTreeTest {
    
    private CircularBufferPool bufferPool;
    private BfTree tree;
    
    @BeforeEach
    public void setUp() {
        bufferPool = new CircularBufferPool(10 * 1024 * 1024); // 10MB
        tree = new BfTree(bufferPool);
    }
    
    @Test
    public void testInitialization() {
        assertNotNull(tree);
        assertEquals(1, tree.getHeight());
        assertNotNull(tree.getRoot());
    }
    
    @Test
    public void testSimpleInsertAndGet() {
        byte[] key = "test_key".getBytes();
        byte[] value = "test_value".getBytes();
        
        assertTrue(tree.put(key, value));
        
        byte[] retrieved = tree.get(key);
        assertNotNull(retrieved);
        assertArrayEquals(value, retrieved);
    }
    
    @Test
    public void testMultipleInserts() {
        int count = 100;
        
        // Insert multiple records
        for (int i = 0; i < count; i++) {
            byte[] key = String.format("key_%05d", i).getBytes();
            byte[] value = String.format("value_%05d", i).getBytes();
            assertTrue(tree.put(key, value));
        }
        
        // Verify all records
        for (int i = 0; i < count; i++) {
            byte[] key = String.format("key_%05d", i).getBytes();
            byte[] value = String.format("value_%05d", i).getBytes();
            byte[] retrieved = tree.get(key);
            assertNotNull(retrieved, "Key not found: key_" + i);
            assertArrayEquals(value, retrieved, "Value mismatch for key_" + i);
        }
    }
    
    @Test
    public void testUpdate() {
        byte[] key = "update_key".getBytes();
        byte[] value1 = "original_value".getBytes();
        byte[] value2 = "updated_value".getBytes();
        
        // Insert original
        assertTrue(tree.put(key, value1));
        assertArrayEquals(value1, tree.get(key));
        
        // Update
        assertTrue(tree.put(key, value2));
        assertArrayEquals(value2, tree.get(key));
    }
    
    @Test
    public void testDelete() {
        byte[] key = "delete_key".getBytes();
        byte[] value = "delete_value".getBytes();
        
        // Insert
        assertTrue(tree.put(key, value));
        assertArrayEquals(value, tree.get(key));
        
        // Delete
        assertTrue(tree.delete(key));
        
        // Verify deleted (tombstone should make it return null)
        byte[] retrieved = tree.get(key);
        assertNull(retrieved, "Deleted key should return null");
    }
    
    @Test
    public void testNonExistentKey() {
        byte[] key = "nonexistent".getBytes();
        byte[] retrieved = tree.get(key);
        assertNull(retrieved);
    }
    
    @Test
    public void testManyInsertsToTriggerGrowth() {
        int count = 1000;
        
        for (int i = 0; i < count; i++) {
            byte[] key = String.format("many_key_%06d", i).getBytes();
            byte[] value = String.format("many_value_%06d", i).getBytes();
            assertTrue(tree.put(key, value));
        }
        
        // Verify random samples
        for (int i = 0; i < count; i += 100) {
            byte[] key = String.format("many_key_%06d", i).getBytes();
            byte[] value = String.format("many_value_%06d", i).getBytes();
            assertArrayEquals(value, tree.get(key));
        }
    }
    
    @Test
    public void testVariableSizeKeysAndValues() {
        // Small key, large value
        tree.put("a".getBytes(), "large_value_123456789".getBytes());
        assertArrayEquals("large_value_123456789".getBytes(), tree.get("a".getBytes()));
        
        // Large key, small value
        tree.put("long_key_123456789".getBytes(), "b".getBytes());
        assertArrayEquals("b".getBytes(), tree.get("long_key_123456789".getBytes()));
        
        // Both large
        tree.put("long_key_abcdefghij".getBytes(), "large_value_0123456789".getBytes());
        assertArrayEquals("large_value_0123456789".getBytes(), 
                         tree.get("long_key_abcdefghij".getBytes()));
    }
    
    @Test
    public void testOrderedInserts() {
        int count = 50;
        
        // Insert in ascending order
        for (int i = 0; i < count; i++) {
            byte[] key = String.format("%03d", i).getBytes();
            byte[] value = String.format("val_%03d", i).getBytes();
            assertTrue(tree.put(key, value));
        }
        
        // Verify all
        for (int i = 0; i < count; i++) {
            byte[] key = String.format("%03d", i).getBytes();
            byte[] value = String.format("val_%03d", i).getBytes();
            assertArrayEquals(value, tree.get(key));
        }
    }
    
    @Test
    public void testReverseOrderedInserts() {
        int count = 50;
        
        // Insert in descending order
        for (int i = count - 1; i >= 0; i--) {
            byte[] key = String.format("%03d", i).getBytes();
            byte[] value = String.format("val_%03d", i).getBytes();
            assertTrue(tree.put(key, value));
        }
        
        // Verify all
        for (int i = 0; i < count; i++) {
            byte[] key = String.format("%03d", i).getBytes();
            byte[] value = String.format("val_%03d", i).getBytes();
            assertArrayEquals(value, tree.get(key));
        }
    }
    
    @Test
    public void testRandomOrderInserts() {
        int count = 100;
        int[] randomOrder = {42, 17, 89, 3, 56, 91, 23, 67, 8, 45, 72, 11, 58, 94, 29, 
                            63, 5, 81, 34, 70, 14, 52, 87, 21, 60, 98, 37, 75, 2, 48};
        
        for (int i : randomOrder) {
            byte[] key = String.format("rand_%03d", i).getBytes();
            byte[] value = String.format("rval_%03d", i).getBytes();
            assertTrue(tree.put(key, value));
        }
        
        for (int i : randomOrder) {
            byte[] key = String.format("rand_%03d", i).getBytes();
            byte[] value = String.format("rval_%03d", i).getBytes();
            assertArrayEquals(value, tree.get(key));
        }
    }
    
    @Test
    public void testEmptyKeyAndValue() {
        byte[] emptyKey = new byte[0];
        byte[] emptyValue = new byte[0];
        
        assertTrue(tree.put(emptyKey, emptyValue));
        assertArrayEquals(emptyValue, tree.get(emptyKey));
    }
    
    @Test
    public void testBinaryKeys() {
        // Test with binary keys (not just strings)
        byte[] binaryKey = {0x00, 0x01, 0x02, (byte) 0xFF};
        byte[] binaryValue = {(byte) 0xDE, (byte) 0xAD, (byte) 0xBE, (byte) 0xEF};
        
        assertTrue(tree.put(binaryKey, binaryValue));
        assertArrayEquals(binaryValue, tree.get(binaryKey));
    }
    
    @Test
    public void testMultipleUpdatesToSameKey() {
        byte[] key = "update_many".getBytes();
        
        for (int i = 0; i < 10; i++) {
            byte[] value = String.format("version_%d", i).getBytes();
            assertTrue(tree.put(key, value));
            assertArrayEquals(value, tree.get(key));
        }
    }
    
    @Test
    public void testGetAfterDelete() {
        byte[] key = "delete_and_get".getBytes();
        byte[] value = "will_be_deleted".getBytes();
        
        tree.put(key, value);
        tree.delete(key);
        assertNull(tree.get(key));
        
        // Re-insert same key
        byte[] newValue = "reinserted".getBytes();
        tree.put(key, newValue);
        assertArrayEquals(newValue, tree.get(key));
    }
}
