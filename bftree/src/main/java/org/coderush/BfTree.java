package org.coderush;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * BF-Tree: A modern, update-intensive B+ Tree optimized for modern hardware.
 * 
 * WHY: Traditional B-Trees suffer from poor cache locality and update performance:
 * 1. Large fixed-size pages (4KB) waste space for small nodes
 * 2. Uniform page sizes don't match access patterns (hot vs cold data)
 * 3. Update-heavy workloads cause fragmentation and wasted space
 * 4. Inner nodes compete with leaves for buffer pool space
 * 
 * The BF-Tree addresses these issues through a two-tier architecture:
 * - Inner nodes: Small (4KB), always in memory, optimized for navigation
 * - Leaf pages: Variable-sized "mini-pages", managed by sophisticated buffer pool
 * 
 * HOW: Core design principles:
 * 
 * 1. INNER NODES (Navigation Layer):
 *    - Pinned in memory (never evicted) for O(1) traversal
 *    - Small footprint (4KB) means thousands fit in memory
 *    - Traditional B-Tree structure with separator keys and child pointers
 *    - Stored in HashMap for instant access
 * 
 * 2. LEAF PAGES (Data Layer):
 *    - Variable-sized (64B to 4KB) based on data volume
 *    - "Mini-pages" can grow without copying (up to next size tier)
 *    - Managed by CircularBufferPool with 3-region eviction
 *    - Support prefix compression for common key prefixes
 * 
 * 3. UPDATE HANDLING:
 *    - In-place updates when page has space (zero-copy)
 *    - Grow page to next tier when needed (realloc without split)
 *    - Split only when page reaches max size (4KB)
 *    - Lazy tombstone cleanup during page merges
 * 
 * 4. TREE GROWTH:
 *    - Grows UPWARD: new root created on root split
 *    - Height increases only when root splits
 *    - Keeps tree balanced naturally
 * 
 * PERFORMANCE CHARACTERISTICS:
 * - Point lookup: O(log n) tree navigation + O(log k) page search
 * - Insert: O(log n) + amortized O(1) for in-place updates
 * - Range scan: O(log n + m) where m = result size
 * - Space: O(n) with variable-sized pages reducing waste
 * 
 * TRADE-OFFS:
 * - Pro: Excellent update performance (in-place when possible)
 * - Pro: Space-efficient (variable-sized pages)
 * - Pro: Fast navigation (pinned inner nodes)
 * - Pro: High concurrency (fine-grained locking)
 * - Con: Inner nodes consume memory (can't be evicted)
 * - Con: More complex than traditional B-Tree
 * - Con: Page growth requires reallocation
 * 
 * CONCURRENCY:
 * - Read-write lock on root for tree structure changes
 * - Lock-free traversal (read lock only)
 * - Page-level synchronization in buffer pool
 * - Optimistic concurrency for updates
 * 
 * WHEN TO USE:
 * - Update-intensive workloads (frequent inserts/updates)
 * - Memory-constrained environments (variable page sizes help)
 * - Hot/cold data patterns (buffer pool optimizes for this)
 * - Range scans common (optimized cross-page navigation)
 * 
 * Thread-safety: Thread-safe for concurrent operations.
 */
public class BfTree {
    private InnerNode root;
    private final CircularBufferPool bufferPool;
    private final ConcurrentHashMap<Long, InnerNode> innerNodes;
    private final AtomicLong nextPageId;
    private final AtomicLong nextNodeId;
    private final ReadWriteLock rootLock;
    private int height;
    
    public BfTree(CircularBufferPool bufferPool) {
        this.bufferPool = bufferPool;
        this.innerNodes = new ConcurrentHashMap<>();
        this.nextPageId = new AtomicLong(1);
        this.nextNodeId = new AtomicLong(1000000);
        this.rootLock = new ReentrantReadWriteLock();
        this.height = 1; // Start with just leaf level
        
        // Initialize with a single leaf page
        long firstLeafId = allocatePageId();
        MiniPage firstLeaf = new MiniPage(firstLeafId);
        bufferPool.put(firstLeafId, firstLeaf);
        
        // Create root pointing to first leaf
        this.root = new InnerNode(allocateNodeId());
        this.root.insert(new byte[0], firstLeafId, firstLeafId);
        innerNodes.put(root.getNodeId(), root);
    }
    
    /**
     * Get value for a key
     */
    public byte[] get(byte[] key) {
        // Traverse to leaf
        long leafId = traverse(key);
        
        // Search in mini-page
        MiniPage page = bufferPool.access(leafId);
        if (page == null) {
            return null;
        }
        
        return page.get(key);
    }
    
    /**
     * Insert or update a key-value pair
     */
    public boolean put(byte[] key, byte[] value) {
        while (true) {
            // Traverse to leaf
            TraversalPath path = traverseWithPath(key);
            long leafId = path.leafId;
            
            // Try to insert into mini-page
            MiniPage page = bufferPool.access(leafId);
            if (page == null) {
                page = new MiniPage(leafId);
                bufferPool.put(leafId, page);
            }
            
            // Try to insert
            if (page.insert(key, value, RecordType.INSERT)) {
                return true;
            }
            
            // Page is full, need to grow or split
            if (page.getNextSize() > 0) {
                // Try to grow
                MiniPage grown = bufferPool.grow(leafId);
                if (grown != null && grown.insert(key, value, RecordType.INSERT)) {
                    return true;
                }
            }
            
            // Need to split the page
            if (!splitLeaf(leafId, path)) {
                // Split failed, retry
                continue;
            }
            
            // Retry insertion after split
        }
    }
    
    /**
     * Delete a key
     */
    public boolean delete(byte[] key) {
        long leafId = traverse(key);
        
        MiniPage page = bufferPool.access(leafId);
        if (page == null) {
            return false;
        }
        
        // Use the dedicated delete method which marks as tombstone
        return page.delete(key);
    }
    
    /**
     * Range scan iterator
     */
    public Iterator<KVPair> scan(byte[] startKey, byte[] endKey) {
        return new RangeScanIterator(startKey, endKey);
    }
    
    /**
     * Traverse tree to find leaf page ID for key
     */
    private long traverse(byte[] key) {
        rootLock.readLock().lock();
        try {
            InnerNode current = root;
            
            // Navigate down the tree
            for (int level = 0; level < height - 1; level++) {
                long childId = current.findChild(key);
                InnerNode child = innerNodes.get(childId);
                if (child == null) {
                    // Child is a leaf page
                    return childId;
                }
                current = child;
            }
            
            // Return leaf page ID
            return current.findChild(key);
            
        } finally {
            rootLock.readLock().unlock();
        }
    }
    
    /**
     * Traverse with full path for split operations
     */
    private TraversalPath traverseWithPath(byte[] key) {
        rootLock.readLock().lock();
        try {
            TraversalPath path = new TraversalPath();
            InnerNode current = root;
            path.addNode(current);
            
            for (int level = 0; level < height - 1; level++) {
                long childId = current.findChild(key);
                InnerNode child = innerNodes.get(childId);
                if (child == null) {
                    path.leafId = childId;
                    return path;
                }
                current = child;
                path.addNode(current);
            }
            
            path.leafId = current.findChild(key);
            return path;
            
        } finally {
            rootLock.readLock().unlock();
        }
    }
    
    /**
     * Split a leaf page with proper record redistribution
     */
    private boolean splitLeaf(long leafId, TraversalPath path) {
        MiniPage page = bufferPool.access(leafId);
        if (page == null) {
            return false;
        }
        
        int recordCount = page.getRecordCount();
        if (recordCount < 2) {
            return false; // Can't split
        }
        
        // Extract all records from the page (skip fence keys at indices 0,1)
        List<Record> records = new ArrayList<>();
        for (int i = 2; i < recordCount + 2; i++) {
            Record rec = page.getRecordAt(i);
            if (rec != null) {
                records.add(rec);
            }
        }
        
        if (records.isEmpty()) {
            return false;
        }
        
        // Sort records by key (they should already be sorted)
        records.sort((r1, r2) -> compareKeys(r1.key, r2.key));
        
        // Find split point (middle)
        int splitPoint = records.size() / 2;
        byte[] separatorKey = records.get(splitPoint).key;
        
        // Create new pages and redistribute
        MiniPage newLeft = new MiniPage(leafId, page.getCurrentSize());
        MiniPage newRight = new MiniPage(allocatePageId(), page.getCurrentSize());
        
        // Insert records into left page (first half)
        for (int i = 0; i < splitPoint; i++) {
            Record rec = records.get(i);
            newLeft.insert(rec.key, rec.value, rec.type);
        }
        
        // Insert records into right page (second half)
        for (int i = splitPoint; i < records.size(); i++) {
            Record rec = records.get(i);
            newRight.insert(rec.key, rec.value, rec.type);
        }
        
        // Replace old page with new left page
        bufferPool.put(leafId, newLeft);
        
        // Insert new right page
        long newLeafId = newRight.getPageId();
        bufferPool.put(newLeafId, newRight);
        
        // Propagate split up the tree
        return propagateSplit(path, separatorKey, leafId, newLeafId);
    }
    
    private int compareKeys(byte[] key1, byte[] key2) {
        int minLen = Math.min(key1.length, key2.length);
        for (int i = 0; i < minLen; i++) {
            int cmp = Byte.compareUnsigned(key1[i], key2[i]);
            if (cmp != 0) return cmp;
        }
        return Integer.compare(key1.length, key2.length);
    }
    
    /**
     * Propagate split up the tree
     */
    private boolean propagateSplit(TraversalPath path, byte[] separatorKey, 
                                   long leftChild, long rightChild) {
        rootLock.writeLock().lock();
        try {
            // Start from parent of split node
            for (int i = path.nodes.size() - 1; i >= 0; i--) {
                InnerNode parent = path.nodes.get(i);
                
                if (!parent.isFull()) {
                    // Parent has space, insert separator
                    parent.insert(separatorKey, leftChild, rightChild);
                    return true;
                }
                
                // Parent is full, need to split
                InnerNode.SplitResult result = parent.split();
                InnerNode newRight = result.rightNode;
                innerNodes.put(newRight.getNodeId(), newRight);
                
                // Update for next iteration
                separatorKey = result.separatorKey;
                leftChild = parent.getNodeId();
                rightChild = newRight.getNodeId();
            }
            
            // Reached root and it was full, create new root
            InnerNode newRoot = new InnerNode(allocateNodeId());
            newRoot.insert(separatorKey, leftChild, rightChild);
            innerNodes.put(newRoot.getNodeId(), newRoot);
            
            root = newRoot;
            height++;
            
            return true;
            
        } finally {
            rootLock.writeLock().unlock();
        }
    }
    
    /**
     * Allocate new page ID
     */
    private long allocatePageId() {
        return nextPageId.getAndIncrement();
    }
    
    /**
     * Allocate new node ID
     */
    private long allocateNodeId() {
        return nextNodeId.getAndIncrement();
    }
    
    // Getters
    public int getHeight() {
        return height;
    }
    
    public InnerNode getRoot() {
        return root;
    }
    
    /**
     * Traversal path tracking
     */
    private static class TraversalPath {
        final List<InnerNode> nodes = new ArrayList<>();
        long leafId;
        
        void addNode(InnerNode node) {
            nodes.add(node);
        }
    }
    
    /**
     * Key-Value pair for range scans
     */
    public static class KVPair {
        public final byte[] key;
        public final byte[] value;
        
        public KVPair(byte[] key, byte[] value) {
            this.key = key;
            this.value = value;
        }
    }
    
    /**
     * Range scan iterator with FULL cross-page navigation
     */
    private class RangeScanIterator implements Iterator<KVPair> {
        private final byte[] endKey;
        private long currentLeafId;
        private MiniPage currentPage;
        private int currentIndex;
        private KVPair nextPair;
        private boolean exhausted;
        
        RangeScanIterator(byte[] startKey, byte[] endKey) {
            this.endKey = endKey;
            this.currentLeafId = traverse(startKey);
            this.currentPage = bufferPool.access(currentLeafId);
            this.currentIndex = 2; // Skip fence keys
            this.exhausted = false;
            this.nextPair = fetchNext();
        }
        
        private KVPair fetchNext() {
            if (exhausted) {
                return null;
            }
            
            while (currentPage != null) {
                // Get records from current page
                while (currentIndex < currentPage.getRecordCount() + 2) {
                    Record rec = currentPage.getRecordAt(currentIndex);
                    currentIndex++;
                    
                    if (rec == null) continue;
                    
                    // Check if within range
                    if (endKey != null && compareKeys(rec.key, endKey) > 0) {
                        exhausted = true;
                        return null; // Past end key
                    }
                    
                    // Skip tombstones and phantoms
                    if (rec.type == RecordType.TOMBSTONE || rec.type == RecordType.PHANTOM) {
                        continue;
                    }
                    
                    return new KVPair(rec.key, rec.value);
                }
                
                // Reached end of current page - navigate to next page using fence keys
                if (!moveToNextPage()) {
                    exhausted = true;
                    return null;
                }
            }
            
            return null;
        }
        
        /**
         * Navigate to next page using fence keys and tree structure
         */
        private boolean moveToNextPage() {
            // Get high fence key from current page (index 1)
            Record highFence = currentPage.getRecordAt(1);
            if (highFence == null || highFence.key.length == 0) {
                // No high fence or empty - we're at the rightmost page
                return false;
            }
            
            // Use the high fence key to find the next page
            // The next page should start right after this fence key
            byte[] searchKey = incrementKey(highFence.key);
            
            // Check if search key exceeds end key
            if (endKey != null && compareKeys(searchKey, endKey) > 0) {
                return false;
            }
            
            // Traverse to find the next leaf page
            long nextLeafId = traverse(searchKey);
            
            // Check if we're on a different page
            if (nextLeafId == currentLeafId) {
                // Still on same page, no more pages to scan
                return false;
            }
            
            // Move to next page
            currentLeafId = nextLeafId;
            currentPage = bufferPool.access(nextLeafId);
            currentIndex = 2; // Reset to skip fence keys
            
            return currentPage != null;
        }
        
        /**
         * Increment a key to find the next possible key
         * Used for navigating past a fence key
         */
        private byte[] incrementKey(byte[] key) {
            if (key == null || key.length == 0) {
                return new byte[] {0};
            }
            
            // Create a copy and increment the last byte
            byte[] result = new byte[key.length];
            System.arraycopy(key, 0, result, 0, key.length);
            
            // Increment from the end, handling overflow
            for (int i = result.length - 1; i >= 0; i--) {
                if ((result[i] & 0xFF) < 255) {
                    result[i]++;
                    return result;
                }
                result[i] = 0; // Overflow, continue to next byte
            }
            
            // All bytes overflowed, append a zero byte
            byte[] extended = new byte[result.length + 1];
            System.arraycopy(result, 0, extended, 0, result.length);
            extended[result.length] = 1;
            return extended;
        }
        
        @Override
        public boolean hasNext() {
            return nextPair != null;
        }
        
        @Override
        public KVPair next() {
            if (nextPair == null) {
                throw new java.util.NoSuchElementException();
            }
            
            KVPair result = nextPair;
            nextPair = fetchNext();
            return result;
        }
    }
}
