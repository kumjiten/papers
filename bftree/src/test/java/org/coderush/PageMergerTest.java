package org.coderush;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Comprehensive tests for PageMerger
 */
public class PageMergerTest {
    
    @Test
    void testShouldMergeUnderfullPage() {
        // Create a sparse page (low utilization)
        MiniPage page = new MiniPage(1, 256);
        page.insert("k1".getBytes(), "v".getBytes(), RecordType.INSERT);
        
        boolean should = PageMerger.shouldMerge(page);
        
        assertTrue(should, "Underfull page should be merged");
    }
    
    @Test
    void testShouldNotMergeFullPage() {
        // Create a well-filled page
        MiniPage page = new MiniPage(1, 128);
        
        // Fill page to good utilization
        for (int i = 0; i < 10; i++) {
            page.insert(("key" + i).getBytes(), "value".getBytes(), RecordType.INSERT);
        }
        
        boolean should = PageMerger.shouldMerge(page);
        
        assertFalse(should, "Well-filled page should not be merged");
    }
    
    @Test
    void testMergeTwoPages() {
        // Create two small pages
        MiniPage left = new MiniPage(1, 128);
        left.insert("a".getBytes(), "val_a".getBytes(), RecordType.INSERT);
        left.insert("b".getBytes(), "val_b".getBytes(), RecordType.INSERT);
        
        MiniPage right = new MiniPage(2, 128);
        right.insert("c".getBytes(), "val_c".getBytes(), RecordType.INSERT);
        right.insert("d".getBytes(), "val_d".getBytes(), RecordType.INSERT);
        
        MiniPage merged = PageMerger.merge(left, right);
        
        assertNotNull(merged, "Merge should succeed");
        assertEquals(4, merged.getRecordCount(), "Should have all records");
        
        // Verify all data present
        assertArrayEquals("val_a".getBytes(), merged.get("a".getBytes()));
        assertArrayEquals("val_b".getBytes(), merged.get("b".getBytes()));
        assertArrayEquals("val_c".getBytes(), merged.get("c".getBytes()));
        assertArrayEquals("val_d".getBytes(), merged.get("d".getBytes()));
    }
    
    @Test
    void testMergeFailsIfTooLarge() {
        // Create two pages that would exceed max size when merged
        MiniPage left = new MiniPage(1, 4096);
        MiniPage right = new MiniPage(2, 4096);
        
        // Fill both pages heavily to exceed 4096 when merged
        for (int i = 0; i < 150; i++) {
            if (!left.insert(("left_key_" + i).getBytes(), ("left_value_data_" + i).getBytes(), RecordType.INSERT)) {
                break;
            }
        }
        for (int i = 0; i < 150; i++) {
            if (!right.insert(("right_key_" + i).getBytes(), ("right_value_data_" + i).getBytes(), RecordType.INSERT)) {
                break;
            }
        }
        
        MiniPage merged = PageMerger.merge(left, right);
        
        // If pages are truly full, merge should fail
        if (left.getRecordCount() + right.getRecordCount() > 100) {
            assertNull(merged, "Merge should fail if result would be too large");
        }
    }
    
    @Test
    void testMergeSkipsTombstones() {
        MiniPage left = new MiniPage(1, 128);
        left.insert("a".getBytes(), "val_a".getBytes(), RecordType.INSERT);
        left.insert("b".getBytes(), new byte[0], RecordType.TOMBSTONE);
        
        MiniPage right = new MiniPage(2, 128);
        right.insert("c".getBytes(), "val_c".getBytes(), RecordType.INSERT);
        
        MiniPage merged = PageMerger.merge(left, right);
        
        assertNotNull(merged, "Merge should succeed");
        assertEquals(2, merged.getRecordCount(), "Should skip tombstone");
        
        assertArrayEquals("val_a".getBytes(), merged.get("a".getBytes()));
        assertNull(merged.get("b".getBytes()), "Tombstone should not be in merged page");
        assertArrayEquals("val_c".getBytes(), merged.get("c".getBytes()));
    }
    
    @Test
    void testCalculateSavings() {
        MiniPage left = new MiniPage(1, 256);
        left.insert("a".getBytes(), "val".getBytes(), RecordType.INSERT);
        
        MiniPage right = new MiniPage(2, 256);
        right.insert("b".getBytes(), "val".getBytes(), RecordType.INSERT);
        
        int savings = PageMerger.calculateSavings(left, right);
        
        assertTrue(savings > 0, "Should have positive savings");
        assertTrue(savings <= 512, "Savings should not exceed combined size");
    }
    
    @Test
    void testCalculateSavingsForLargePages() {
        // Test savings calculation for large pages
        MiniPage left = new MiniPage(1, 4096);
        MiniPage right = new MiniPage(2, 4096);
        
        // Fill both moderately
        for (int i = 0; i < 50; i++) {
            left.insert(("key" + i).getBytes(), ("value" + i).getBytes(), RecordType.INSERT);
            right.insert(("key" + (i + 50)).getBytes(), ("value" + (i + 50)).getBytes(), RecordType.INSERT);
        }
        
        int savings = PageMerger.calculateSavings(left, right);
        
        // Savings can be positive or zero depending on whether merge is possible
        assertTrue(savings >= 0, "Savings should be non-negative");
    }
    
    @Test
    void testMergeEmptyPages() {
        MiniPage left = new MiniPage(1, 64);
        MiniPage right = new MiniPage(2, 64);
        
        MiniPage merged = PageMerger.merge(left, right);
        
        assertNotNull(merged, "Should merge empty pages");
        assertEquals(0, merged.getRecordCount(), "Merged page should be empty");
    }
    
    @Test
    void testMergePreservesOrder() {
        MiniPage left = new MiniPage(1, 256);
        left.insert("a".getBytes(), "1".getBytes(), RecordType.INSERT);
        left.insert("c".getBytes(), "3".getBytes(), RecordType.INSERT);
        
        MiniPage right = new MiniPage(2, 256);
        right.insert("e".getBytes(), "5".getBytes(), RecordType.INSERT);
        right.insert("g".getBytes(), "7".getBytes(), RecordType.INSERT);
        
        MiniPage merged = PageMerger.merge(left, right);
        
        assertNotNull(merged, "Merge should succeed");
        
        // Verify all keys accessible
        assertArrayEquals("1".getBytes(), merged.get("a".getBytes()));
        assertArrayEquals("3".getBytes(), merged.get("c".getBytes()));
        assertArrayEquals("5".getBytes(), merged.get("e".getBytes()));
        assertArrayEquals("7".getBytes(), merged.get("g".getBytes()));
    }
    
    @Test
    void testShouldMergeEmptyPage() {
        MiniPage empty = new MiniPage(1, 256);
        
        boolean should = PageMerger.shouldMerge(empty);
        
        assertFalse(should, "Empty page should not be merged");
    }
    
    @Test
    void testMergeWithDifferentSizes() {
        MiniPage small = new MiniPage(1, 64);
        small.insert("a".getBytes(), "1".getBytes(), RecordType.INSERT);
        
        MiniPage large = new MiniPage(2, 256);
        large.insert("b".getBytes(), "2".getBytes(), RecordType.INSERT);
        large.insert("c".getBytes(), "3".getBytes(), RecordType.INSERT);
        
        MiniPage merged = PageMerger.merge(small, large);
        
        assertNotNull(merged, "Should merge pages of different sizes");
        assertEquals(3, merged.getRecordCount(), "Should have all records");
    }
    
    @Test
    void testMergeResultSize() {
        MiniPage left = new MiniPage(1, 128);
        left.insert("key1".getBytes(), "value1".getBytes(), RecordType.INSERT);
        
        MiniPage right = new MiniPage(2, 128);
        right.insert("key2".getBytes(), "value2".getBytes(), RecordType.INSERT);
        
        MiniPage merged = PageMerger.merge(left, right);
        
        assertNotNull(merged, "Merge should succeed");
        
        // Merged size should be appropriate
        int mergedSize = merged.getCurrentSize();
        assertTrue(mergedSize >= 64, "Merged size should be at least 64 bytes");
        assertTrue(mergedSize <= 4096, "Merged size should not exceed max");
        assertTrue(mergedSize < left.getCurrentSize() + right.getCurrentSize(),
                  "Merged size should be less than combined");
    }
}
