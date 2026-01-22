package org.coderush;

import java.nio.ByteBuffer;

/**
 * Inner node for tree navigation with fixed 4KB size, always pinned in memory.
 * 
 * WHY: In BF-Tree's two-tier architecture, inner nodes serve purely for navigation
 * while leaves hold data. By pinning inner nodes in memory (never evicting them),
 * we achieve O(1) tree traversal without disk I/O. Since inner nodes are small
 * and numerous lookups traverse them, keeping them hot in memory is critical.
 * 
 * Fixed 4KB size trades off:
 * - Larger size = Higher fanout = Shorter tree = Fewer levels to traverse
 * - Memory cost acceptable since only navigation metadata, not actual data
 * 
 * HOW: Classic B-Tree structure with separator keys and child pointers:
 * ```
 * [P0] [K0] [P1] [K1] [P2] ... [Pn]
 *  ↓    ↓    ↓    ↓    ↓         ↓
 * <K0  K0  <K1  K1  <K2  ...   ≥Kn
 * ```
 * 
 * NAVIGATION: Binary search finds correct child pointer in O(log k) where
 * k = number of keys (typically ~200). Result: Fast traversal.
 * 
 * PINNING STRATEGY:
 * - Stored in ConcurrentHashMap (BfTree.innerNodes)
 * - Never evicted from memory
 * - Memory cost: ~4KB × (n/fanout) where n = total keys
 * - Example: 1B keys, fanout 200 → ~5M inner nodes → ~20GB memory
 * 
 * VERSIONING:
 * - Version number increments on every modification
 * - Enables optimistic latch coupling (read without locking)
 * - Reader checks version before/after, retries if changed
 * - Reduces lock contention on hot paths
 * 
 * SPLIT STRATEGY:
 * When node full (200 keys), split at midpoint:
 * - Left node keeps first half
 * - Right node gets second half  
 * - Middle key becomes separator in parent
 * - Propagate split upward if parent also full
 * 
 * TRADE-OFFS:
 * - Pro: O(1) tree traversal (no disk reads)
 * - Pro: High fanout (200+) keeps tree short
 * - Pro: Simple fixed-size allocation
 * - Pro: Optimistic versioning reduces lock contention
 * - Con: Memory overhead (all inner nodes pinned)
 * - Con: No eviction (must fit in memory)
 * - Con: Fixed size wastes space for small nodes
 * 
 * PERFORMANCE:
 * - Lookup: O(log k) binary search, k ≈ 200 → ~8 comparisons
 * - Insert: O(log k) find + O(k) shift → amortized O(1) with splits
 * - Split: O(k) copy → ~200 copies
 * - Memory: 4KB per node, never evicted
 * 
 * Thread-safety: Not thread-safe. Use tree-level locking.
 */
public class InnerNode {
    private static final int NODE_SIZE = 4096; // 4KB fixed size
    private static final int MAX_CHILDREN = 200; // Conservative fanout
    
    private final ByteBuffer buffer;
    private final NodeMeta nodeMeta;
    private final long nodeId;
    
    // Separator keys and child pointers
    private byte[][] separatorKeys;
    private long[] childPointers;
    private int keyCount; // Number of separator keys
    
    private long version; // For optimistic latch coupling
    
    public InnerNode(long nodeId) {
        this.nodeId = nodeId;
        this.buffer = ByteBuffer.allocateDirect(NODE_SIZE);
        this.nodeMeta = new NodeMeta(NODE_SIZE, NodeMeta.PageType.INNER);
        this.nodeMeta.writeTo(buffer, 0);
        
        this.separatorKeys = new byte[MAX_CHILDREN][];
        this.childPointers = new long[MAX_CHILDREN + 1];
        this.keyCount = 0;
        this.version = 0;
    }
    
    /**
     * Find child pointer for given key using binary search
     */
    public long findChild(byte[] key) {
        if (keyCount == 0) {
            return childPointers[0];
        }
        
        int pos = binarySearch(key);
        return childPointers[pos];
    }
    
    /**
     * Binary search for child position
     * Returns index of child pointer to follow
     */
    private int binarySearch(byte[] key) {
        int low = 0;
        int high = keyCount - 1;
        
        while (low <= high) {
            int mid = (low + high) >>> 1;
            int cmp = compareKeys(key, separatorKeys[mid]);
            
            if (cmp < 0) {
                high = mid - 1;
            } else if (cmp > 0) {
                low = mid + 1;
            } else {
                return mid + 1; // Key equals separator, go to right child
            }
        }
        
        return low; // Position where key would be inserted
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
     * Insert separator key and child pointer
     * Called during split propagation
     */
    public boolean insert(byte[] separatorKey, long leftChild, long rightChild) {
        if (isFull()) {
            return false;
        }
        
        int pos = binarySearch(separatorKey);
        
        // Shift keys and pointers to make room
        if (pos < keyCount) {
            System.arraycopy(separatorKeys, pos, separatorKeys, pos + 1, keyCount - pos);
            System.arraycopy(childPointers, pos + 1, childPointers, pos + 2, keyCount - pos);
        }
        
        separatorKeys[pos] = separatorKey;
        childPointers[pos] = leftChild;
        childPointers[pos + 1] = rightChild;
        
        keyCount++;
        nodeMeta.setValueCount(keyCount);
        nodeMeta.writeTo(buffer, 0);
        
        version++;
        return true;
    }
    
    /**
     * Check if node needs to split
     */
    public boolean isFull() {
        // Leave some margin for safety
        return keyCount >= MAX_CHILDREN - 1;
    }
    
    /**
     * Split this node into two nodes
     * Returns: [separator key, new right node]
     */
    public SplitResult split() {
        int midPoint = keyCount / 2;
        byte[] separatorKey = separatorKeys[midPoint];
        
        // Create new right node
        InnerNode rightNode = new InnerNode(nodeId + 1000000); // Temp ID strategy
        
        // Copy right half to new node
        int rightCount = keyCount - midPoint - 1;
        for (int i = 0; i < rightCount; i++) {
            rightNode.separatorKeys[i] = separatorKeys[midPoint + 1 + i];
            rightNode.childPointers[i] = childPointers[midPoint + 1 + i];
        }
        rightNode.childPointers[rightCount] = childPointers[keyCount];
        rightNode.keyCount = rightCount;
        rightNode.nodeMeta.setValueCount(rightCount);
        rightNode.nodeMeta.writeTo(rightNode.buffer, 0);
        
        // Update this node to keep left half
        for (int i = midPoint; i < keyCount; i++) {
            separatorKeys[i] = null;
        }
        keyCount = midPoint;
        nodeMeta.setValueCount(keyCount);
        nodeMeta.writeTo(buffer, 0);
        
        version++;
        return new SplitResult(separatorKey, rightNode);
    }
    
    /**
     * Get all child pointers (for range scans)
     */
    public long[] getChildPointers() {
        long[] result = new long[keyCount + 1];
        System.arraycopy(childPointers, 0, result, 0, keyCount + 1);
        return result;
    }
    
    /**
     * Get separator key at index
     */
    public byte[] getSeparatorKey(int index) {
        if (index < 0 || index >= keyCount) {
            return null;
        }
        return separatorKeys[index];
    }
    
    // Getters
    public long getNodeId() {
        return nodeId;
    }
    
    public int getKeyCount() {
        return keyCount;
    }
    
    public long getVersion() {
        return version;
    }
    
    public boolean isEmpty() {
        return keyCount == 0;
    }
    
    /**
     * Result of splitting a node
     */
    public static class SplitResult {
        public final byte[] separatorKey;
        public final InnerNode rightNode;
        
        public SplitResult(byte[] separatorKey, InnerNode rightNode) {
            this.separatorKey = separatorKey;
            this.rightNode = rightNode;
        }
    }
    
    @Override
    public String toString() {
        return String.format("InnerNode[id=%d, keys=%d, version=%d]",
                nodeId, keyCount, version);
    }
}
