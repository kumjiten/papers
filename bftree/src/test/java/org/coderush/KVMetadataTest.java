package org.coderush;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for KVMetadata bit-packed structure
 */
public class KVMetadataTest {

    @Test
    public void testBasicCreation() {
        KVMetadata meta = new KVMetadata(100, 200, 300, RecordType.INSERT);
        
        assertEquals(100, meta.getKeySize());
        assertEquals(200, meta.getValueSize());
        assertEquals(300, meta.getOffset());
        assertEquals(RecordType.INSERT, meta.getType());
        assertFalse(meta.isFence());
        assertFalse(meta.getRefBit());
    }
    
    @Test
    public void testBitPacking() {
        KVMetadata meta = new KVMetadata(1234, 5678, 9012, RecordType.CACHE);
        
        // Verify all fields are correctly stored
        assertEquals(1234, meta.getKeySize());
        assertEquals(5678, meta.getValueSize());
        assertEquals(9012, meta.getOffset());
        assertEquals(RecordType.CACHE, meta.getType());
    }
    
    @Test
    public void testAllRecordTypes() {
        for (RecordType type : RecordType.values()) {
            KVMetadata meta = new KVMetadata(10, 20, 30, type);
            assertEquals(type, meta.getType());
        }
    }
    
    @Test
    public void testFenceKeyFlag() {
        KVMetadata meta = new KVMetadata(10, 20, 30, RecordType.PHANTOM);
        
        assertFalse(meta.isFence());
        meta.setFence(true);
        assertTrue(meta.isFence());
        meta.setFence(false);
        assertFalse(meta.isFence());
    }
    
    @Test
    public void testRefBit() {
        KVMetadata meta = new KVMetadata(10, 20, 30, RecordType.INSERT);
        
        assertFalse(meta.getRefBit());
        meta.setRefBit(true);
        assertTrue(meta.getRefBit());
        meta.setRefBit(false);
        assertFalse(meta.getRefBit());
    }
    
    @Test
    public void testLookAhead() {
        KVMetadata meta = new KVMetadata(10, 20, 30, RecordType.INSERT);
        
        short lookAhead = (short) 0xABCD;
        meta.setLookAhead(lookAhead);
        assertEquals(lookAhead, meta.getLookAhead());
    }
    
    @Test
    public void testPackedSerialization() {
        KVMetadata meta1 = new KVMetadata(100, 200, 300, RecordType.TOMBSTONE);
        meta1.setFence(true);
        meta1.setRefBit(true);
        meta1.setLookAhead((short) 0x1234);
        
        // Get packed representation
        long packed = meta1.getPacked();
        
        // Create new instance from packed
        KVMetadata meta2 = new KVMetadata(packed);
        
        // Verify all fields match
        assertEquals(meta1.getKeySize(), meta2.getKeySize());
        assertEquals(meta1.getValueSize(), meta2.getValueSize());
        assertEquals(meta1.getOffset(), meta2.getOffset());
        assertEquals(meta1.getType(), meta2.getType());
        assertEquals(meta1.isFence(), meta2.isFence());
        assertEquals(meta1.getRefBit(), meta2.getRefBit());
        assertEquals(meta1.getLookAhead(), meta2.getLookAhead());
    }
    
    @Test
    public void testMaxValues() {
        // Test maximum values for each field
        int maxKeySize = 0x3FFF; // 14 bits
        int maxValueSize = 0x3FFF; // 14 bits
        int maxOffset = 0xFFFF; // 16 bits
        
        KVMetadata meta = new KVMetadata(maxKeySize, maxValueSize, maxOffset, RecordType.INSERT);
        
        assertEquals(maxKeySize, meta.getKeySize());
        assertEquals(maxValueSize, meta.getValueSize());
        assertEquals(maxOffset, meta.getOffset());
    }
    
    @Test
    public void testSizeIs8Bytes() {
        assertEquals(8, KVMetadata.size());
    }
    
    @Test
    public void testIndependentFields() {
        KVMetadata meta = new KVMetadata(100, 200, 300, RecordType.INSERT);
        
        // Modify one field at a time and verify others don't change
        meta.setKeySize(150);
        assertEquals(150, meta.getKeySize());
        assertEquals(200, meta.getValueSize());
        assertEquals(300, meta.getOffset());
        
        meta.setValueSize(250);
        assertEquals(150, meta.getKeySize());
        assertEquals(250, meta.getValueSize());
        assertEquals(300, meta.getOffset());
        
        meta.setOffset(350);
        assertEquals(150, meta.getKeySize());
        assertEquals(250, meta.getValueSize());
        assertEquals(350, meta.getOffset());
    }
}
