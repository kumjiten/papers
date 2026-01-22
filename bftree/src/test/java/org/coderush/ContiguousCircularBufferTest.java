package org.coderush;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Comprehensive tests for ContiguousCircularBuffer
 */
public class ContiguousCircularBufferTest {
    
    private ContiguousCircularBuffer buffer;
    private static final long POOL_SIZE = 1024 * 1024; // 1MB
    
    @BeforeEach
    void setUp() {
        buffer = new ContiguousCircularBuffer(POOL_SIZE);
    }
    
    @Test
    void testBasicAllocation() {
        long pageId = 1;
        int size = 256;
        
        long offset = buffer.allocate(pageId, size);
        
        assertTrue(offset >= 0, "Allocation should succeed");
        assertTrue(buffer.contains(pageId), "Page should exist");
        assertEquals(1, buffer.getPageCount(), "Should have 1 page");
    }
    
    @Test
    void testWriteAndRead() {
        long pageId = 1;
        byte[] data = "Hello, Bf-Tree!".getBytes();
        ByteBuffer writeBuffer = ByteBuffer.wrap(data);
        
        boolean written = buffer.write(pageId, writeBuffer);
        assertTrue(written, "Write should succeed");
        
        ByteBuffer readBuffer = buffer.read(pageId);
        assertNotNull(readBuffer, "Read should return data");
        
        byte[] readData = new byte[data.length];
        readBuffer.get(readData);
        assertArrayEquals(data, readData, "Read data should match written data");
    }
    
    @Test
    void testMultiplePages() {
        int pageCount = 10;
        
        for (long i = 1; i <= pageCount; i++) {
            byte[] data = ("Page " + i).getBytes();
            ByteBuffer buffer = ByteBuffer.wrap(data);
            assertTrue(this.buffer.write(i, buffer), "Write should succeed for page " + i);
        }
        
        assertEquals(pageCount, buffer.getPageCount(), "Should have all pages");
        
        // Verify all pages
        for (long i = 1; i <= pageCount; i++) {
            ByteBuffer read = buffer.read(i);
            assertNotNull(read, "Page " + i + " should exist");
        }
    }
    
    @Test
    void testEviction() {
        long pageId = 1;
        byte[] data = "Test data".getBytes();
        buffer.write(pageId, ByteBuffer.wrap(data));
        
        assertTrue(buffer.contains(pageId), "Page should exist before eviction");
        
        boolean evicted = buffer.evict(pageId);
        assertTrue(evicted, "Eviction should succeed");
        assertFalse(buffer.contains(pageId), "Page should not exist after eviction");
    }
    
    @Test
    void testInPlaceRegion() {
        // In-place region is first 90% of pool
        long inPlaceThreshold = (long) (POOL_SIZE * 0.90);
        
        // Allocate small pages in in-place region
        for (long i = 1; i <= 100; i++) {
            byte[] data = new byte[100];
            buffer.write(i, ByteBuffer.wrap(data));
        }
        
        ContiguousCircularBuffer.BufferStats stats = buffer.getStats();
        assertTrue(stats.inPlaceUpdates > 0, "Should have in-place updates");
    }
    
    @Test
    void testCopyOnAccessRegion() {
        // Fill buffer to reach copy-on-access region (last 10%)
        int pageSize = 1024;
        int numPages = (int) (POOL_SIZE / pageSize);
        
        // Fill most of the buffer
        for (long i = 1; i < numPages - 10; i++) {
            byte[] data = new byte[pageSize];
            buffer.write(i, ByteBuffer.wrap(data));
        }
        
        ContiguousCircularBuffer.BufferStats stats = buffer.getStats();
        assertTrue(stats.allocations > 0, "Should have allocations");
    }
    
    @Test
    void testUtilization() {
        double initialUtil = buffer.getUtilization();
        assertEquals(0.0, initialUtil, 0.01, "Initial utilization should be ~0%");
        
        // Add some pages
        for (long i = 1; i <= 10; i++) {
            byte[] data = new byte[1024];
            buffer.write(i, ByteBuffer.wrap(data));
        }
        
        double afterUtil = buffer.getUtilization();
        assertTrue(afterUtil > initialUtil, "Utilization should increase");
        assertTrue(afterUtil < 100.0, "Utilization should be < 100%");
    }
    
    @Test
    void testStatistics() {
        // Perform various operations
        buffer.write(1, ByteBuffer.wrap(new byte[100]));
        buffer.write(2, ByteBuffer.wrap(new byte[100]));
        buffer.evict(1);
        buffer.read(2);
        
        ContiguousCircularBuffer.BufferStats stats = buffer.getStats();
        
        assertTrue(stats.allocations >= 2, "Should have at least 2 allocations");
        assertEquals(1, stats.evictions, "Should have 1 eviction");
        assertEquals(1, stats.activePages, "Should have 1 active page");
        assertTrue(stats.utilization >= 0, "Utilization should be >= 0");
    }
    
    @Test
    void testDuplicateAllocation() {
        long pageId = 1;
        
        long offset1 = buffer.allocate(pageId, 100);
        long offset2 = buffer.allocate(pageId, 100);
        
        assertEquals(offset1, offset2, "Duplicate allocation should return same offset");
    }
    
    @Test
    void testZeroSizeAllocation() {
        long pageId = 1;
        long offset = buffer.allocate(pageId, 0);
        assertTrue(offset >= 0, "Zero size allocation should succeed");
    }
    
    @Test
    void testLargePageAllocation() {
        long pageId = 1;
        int largeSize = 4096; // 4KB page
        
        byte[] data = new byte[largeSize];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i % 256);
        }
        
        boolean written = buffer.write(pageId, ByteBuffer.wrap(data));
        assertTrue(written, "Large page write should succeed");
        
        ByteBuffer read = buffer.read(pageId);
        assertNotNull(read, "Large page read should succeed");
        assertEquals(largeSize, read.remaining(), "Read size should match");
    }
    
    @Test
    void testSequentialWrites() {
        int numPages = 50;
        
        for (long i = 1; i <= numPages; i++) {
            byte[] data = ("Page " + i).getBytes();
            assertTrue(buffer.write(i, ByteBuffer.wrap(data)), 
                      "Sequential write " + i + " should succeed");
        }
        
        // Verify all can be read back
        for (long i = 1; i <= numPages; i++) {
            ByteBuffer read = buffer.read(i);
            assertNotNull(read, "Page " + i + " should be readable");
        }
    }
    
    @Test
    void testNonExistentPageRead() {
        ByteBuffer result = buffer.read(999);
        assertNull(result, "Reading non-existent page should return null");
    }
    
    @Test
    void testEvictNonExistentPage() {
        boolean result = buffer.evict(999);
        assertFalse(result, "Evicting non-existent page should return false");
    }
    
    @Test
    void testBufferWrapAround() {
        // Fill buffer to cause wrap around
        int pageSize = 10000;
        int numPages = (int) (POOL_SIZE / pageSize) + 5;
        
        for (long i = 1; i <= numPages; i++) {
            byte[] data = new byte[pageSize];
            buffer.write(i, ByteBuffer.wrap(data));
        }
        
        ContiguousCircularBuffer.BufferStats stats = buffer.getStats();
        assertTrue(stats.allocations >= numPages, "Should handle wrap around");
    }
}
