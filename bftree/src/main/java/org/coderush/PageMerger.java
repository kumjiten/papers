package org.coderush;

/**
 * Page merge operations for space reclamation in B-Trees.
 * 
 * WHY: Delete-heavy workloads cause pages to become underfull, wasting space and
 * reducing cache effectiveness. A tree with many sparse pages has poor space
 * utilization and may require more I/Os for scans due to traversing more pages.
 * Merging underfull pages addresses this by consolidating data.
 * 
 * HOW: When a page's utilization drops below 40%, it becomes a merge candidate.
 * We attempt to merge it with a sibling page:
 * 1. Calculate combined size of records (excluding tombstones)
 * 2. If combined size fits in max page size (4096 bytes), create merged page
 * 3. Copy records from both pages, filtering out tombstones
 * 4. Free the now-unused page
 * 
 * WHEN TO MERGE:
 * - After bulk deletes (many tombstones)
 * - During background compaction
 * - When page utilization drops below threshold
 * 
 * TRADE-OFFS:
 * - Pro: Reclaims wasted space (can save 50%+ space after deletes)
 * - Pro: Improves scan performance (fewer pages to traverse)
 * - Pro: Better cache utilization (fewer pages means more data cached)
 * - Con: CPU overhead during merge (copying records)
 * - Con: Temporary write amplification (rewrite merged page)
 * - Con: May need to update parent node pointers
 * 
 * OPTIMIZATION: Tombstones are filtered out during merge. This is the primary
 * opportunity to reclaim space from deleted records. Without merging, tombstones
 * would permanently occupy space until the entire page is deleted.
 * 
 * THRESHOLD RATIONALE: 40% threshold balances merge frequency with effectiveness.
 * - Too low (e.g., 10%): Rarely triggers, space waste accumulates
 * - Too high (e.g., 70%): Excessive merging, high CPU overhead
 * - 40%: Good balance for most workloads
 * 
 * Thread-safety: Not thread-safe. Caller must synchronize access to pages.
 */
public class PageMerger {
    
    // Merge threshold: merge if utilization < 40%
    private static final double MERGE_THRESHOLD = 0.40;
    
    /**
     * Check if page should be merged due to low utilization
     */
    public static boolean shouldMerge(MiniPage page) {
        int currentSize = page.getCurrentSize();
        int usedSize = page.getUsedSize();
        double utilization = (double) usedSize / currentSize;
        
        return utilization < MERGE_THRESHOLD && page.getRecordCount() > 0;
    }
    
    /**
     * Merge two pages into one
     * 
     * @param left Left page (lower keys)
     * @param right Right page (higher keys)
     * @return Merged page, or null if merge not possible
     */
    public static MiniPage merge(MiniPage left, MiniPage right) {
        // Calculate required size for merged page
        int totalRecords = left.getRecordCount() + right.getRecordCount();
        int totalDataSize = calculateDataSize(left) + calculateDataSize(right);
        int requiredSize = NodeMeta.SIZE + 
                          (totalRecords + 2) * KVMetadata.size() + 
                          totalDataSize;
        
        // Check if merge is possible
        if (requiredSize > 4096) {
            return null; // Would exceed max page size
        }
        
        // Determine appropriate size for merged page
        int mergedSize = roundToNextSize(requiredSize);
        
        // Create new page with appropriate size
        MiniPage merged = new MiniPage(left.getPageId(), mergedSize);
        
        // Set fence keys (low from left, high from right)
        byte[] lowFence = extractFenceKey(left, true);
        byte[] highFence = extractFenceKey(right, false);
        merged.setFenceKeys(lowFence, highFence);
        
        // Copy all records from left page
        copyRecords(left, merged);
        
        // Copy all records from right page
        copyRecords(right, merged);
        
        return merged;
    }
    
    /**
     * Calculate total data size for a page (keys + values)
     */
    private static int calculateDataSize(MiniPage page) {
        int size = 0;
        for (int i = 2; i < page.getRecordCount() + 2; i++) {
            Record rec = page.getRecordAt(i);
            if (rec != null) {
                size += rec.key.length + rec.value.length;
            }
        }
        return size;
    }
    
    /**
     * Extract fence key from page
     */
    private static byte[] extractFenceKey(MiniPage page, boolean isLow) {
        Record rec = page.getRecordAt(isLow ? 0 : 1);
        return rec != null ? rec.key : new byte[0];
    }
    
    /**
     * Copy all records from source to target page
     */
    private static void copyRecords(MiniPage source, MiniPage target) {
        for (int i = 2; i < source.getRecordCount() + 2; i++) {
            Record rec = source.getRecordAt(i);
            if (rec != null && rec.type != RecordType.TOMBSTONE) {
                target.insert(rec.key, rec.value, rec.type);
            }
        }
    }
    
    /**
     * Round size to next available page size
     */
    private static int roundToNextSize(int size) {
        int[] sizes = {64, 128, 256, 512, 1024, 2048, 4096};
        for (int s : sizes) {
            if (size <= s) return s;
        }
        return 4096;
    }
    
    /**
     * Calculate space saved by merging two pages
     */
    public static int calculateSavings(MiniPage left, MiniPage right) {
        int currentSize = left.getCurrentSize() + right.getCurrentSize();
        
        int totalRecords = left.getRecordCount() + right.getRecordCount();
        int totalDataSize = calculateDataSize(left) + calculateDataSize(right);
        int mergedSize = roundToNextSize(
            NodeMeta.SIZE + (totalRecords + 2) * KVMetadata.size() + totalDataSize
        );
        
        return Math.max(0, currentSize - mergedSize);
    }
}
