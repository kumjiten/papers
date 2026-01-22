package org.coderush;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Variable-length mini-page that can grow from 64B to 4KB
 * Serves three purposes:
 * 1. Cache hot records (record-level caching)
 * 2. Buffer recent updates (write buffering)
 * 3. Cache range gaps (page-level caching when grown to 4KB)
 */
public class MiniPage {
    // Size progression: 64B -> 128B -> 256B -> 512B -> 1KB -> 2KB -> 4KB
    private static final int[] SIZE_LEVELS = { 64, 128, 256, 512, 1024, 2048, 4096 };
    private static final int MIN_SIZE = 64;
    private static final int MAX_SIZE = 4096;
    private static final int MERGE_THRESHOLD = 2048; // Merge to disk when > 2KB

    private final long pageId;
    private ByteBuffer buffer;
    private int currentSize;
    private int usedSize;
    private int recordCount;
    private List<KVMetadata> metadata;
    private boolean dirty;
    private long lastAccessTime;

    public MiniPage(long pageId) {
        this(pageId, MIN_SIZE);
    }

    public MiniPage(long pageId, int initialSize) {
        this.pageId = pageId;
        this.currentSize = roundToNextSize(initialSize);
        this.buffer = ByteBuffer.allocateDirect(currentSize);
        this.usedSize = 12; // Node metadata header
        this.recordCount = 0;
        this.metadata = new ArrayList<>();
        this.dirty = false;
        this.lastAccessTime = System.nanoTime();
    }

    private int roundToNextSize(int size) {
        for (int level : SIZE_LEVELS) {
            if (size <= level)
                return level;
        }
        return MAX_SIZE;
    }

    public int getNextSize() {
        for (int level : SIZE_LEVELS) {
            if (level > currentSize)
                return level;
        }
        return 0; // Already at max size
    }

    public boolean hasSpace(int keySize, int valueSize) {
        int requiredSpace = KVMetadata.size() + keySize + valueSize;
        return (usedSize + requiredSpace) <= currentSize;
    }

    /**
     * Insert a record into the mini-page (sorted order maintained)
     */
    public boolean insert(byte[] key, byte[] value, RecordType type) {
        if (!hasSpace(key.length, value.length)) {
            return false;
        }

        int insertPos = binarySearch(key);
        if (insertPos < 0) {
            insertPos = -(insertPos + 1);
        } else {
            KVMetadata existing = metadata.get(insertPos);
            if (existing.getKeySize() == key.length &&
                    existing.getValueSize() == value.length) {
                updateRecord(insertPos, key, value, type);
                return true;
            }
            deleteRecord(insertPos);
        }

        int dataOffset = currentSize - usedSize - key.length - value.length;
        KVMetadata meta = new KVMetadata(key.length, value.length, dataOffset, type);

        if (key.length >= 2) {
            short lookAhead = (short) ((key[0] << 8) | (key[1] & 0xFF));
            meta.setLookAhead(lookAhead);
        }

        metadata.add(insertPos, meta);

        buffer.position(dataOffset);
        buffer.put(key);
        buffer.put(value);

        recordCount++;
        usedSize += KVMetadata.size() + key.length + value.length;
        dirty = type.isDirty();
        lastAccessTime = System.nanoTime();

        return true;
    }

    /**
     * Binary search with look-ahead optimization
     */
    private int binarySearch(byte[] key) {
        int low = 0;
        int high = metadata.size() - 1;

        short searchLookAhead = 0;
        if (key.length >= 2) {
            searchLookAhead = (short) ((key[0] << 8) | (key[1] & 0xFF));
        }

        while (low <= high) {
            int mid = (low + high) >>> 1;
            KVMetadata meta = metadata.get(mid);

            int cmp = Short.compare(searchLookAhead, meta.getLookAhead());

            if (cmp == 0) {
                byte[] storedKey = getKey(mid);
                cmp = compareKeys(key, storedKey);
            }

            if (cmp < 0) {
                high = mid - 1;
            } else if (cmp > 0) {
                low = mid + 1;
            } else {
                return mid;
            }
        }
        return -(low + 1);
    }

    private byte[] getKey(int index) {
        KVMetadata meta = metadata.get(index);
        byte[] key = new byte[meta.getKeySize()];
        buffer.position(meta.getOffset());
        buffer.get(key);
        return key;
    }

    private byte[] getValue(int index) {
        KVMetadata meta = metadata.get(index);
        byte[] value = new byte[meta.getValueSize()];
        buffer.position(meta.getOffset() + meta.getKeySize());
        buffer.get(value);
        return value;
    }

    private int compareKeys(byte[] key1, byte[] key2) {
        int minLen = Math.min(key1.length, key2.length);
        for (int i = 0; i < minLen; i++) {
            int cmp = Byte.compare(key1[i], key2[i]);
            if (cmp != 0)
                return cmp;
        }
        return Integer.compare(key1.length, key2.length);
    }

    private void updateRecord(int index, byte[] key, byte[] value, RecordType type) {
        KVMetadata meta = metadata.get(index);
        buffer.position(meta.getOffset());
        buffer.put(key);
        buffer.put(value);

        if (meta.getType() != type) {
            metadata.set(index, new KVMetadata(key.length, value.length,
                    meta.getOffset(), type));
        }

        dirty = type.isDirty();
        lastAccessTime = System.nanoTime();
    }

    private void deleteRecord(int index) {
        KVMetadata meta = metadata.get(index);
        metadata.remove(index);
        recordCount--;
        usedSize -= KVMetadata.size() + meta.getKeySize() + meta.getValueSize();
    }

    public byte[] get(byte[] key) {
        lastAccessTime = System.nanoTime();

        int index = binarySearch(key);
        if (index < 0) {
            return null;
        }

        KVMetadata meta = metadata.get(index);

        if (meta.getType() == RecordType.PHANTOM ||
                meta.getType() == RecordType.TOMBSTONE) {
            return null;
        }

        meta.setRefBit(true);
        return getValue(index);
    }

    public boolean shouldMerge() {
        return dirty && (currentSize >= MERGE_THRESHOLD || getNextSize() == 0);
    }

    /**
     * Grow mini-page using RCU pattern
     */
    public MiniPage grow() {
        int nextSize = getNextSize();
        if (nextSize == 0) {
            return null;
        }

        MiniPage newPage = new MiniPage(pageId, nextSize);

        for (int i = 0; i < metadata.size(); i++) {
            byte[] key = getKey(i);
            byte[] value = getValue(i);
            RecordType type = metadata.get(i).getType();
            newPage.insert(key, value, type);
        }

        return newPage;
    }

    /**
     * Shrink by removing cold records
     */
    public MiniPage shrink() {
        List<Integer> toRemove = new ArrayList<>();
        for (int i = 0; i < metadata.size(); i++) {
            if (!metadata.get(i).getRefBit()) {
                toRemove.add(i);
            } else {
                metadata.get(i).setRefBit(false);
            }
        }

        Collections.reverse(toRemove);
        for (int index : toRemove) {
            deleteRecord(index);
        }

        int newSize = roundToNextSize(usedSize);
        if (newSize >= currentSize) {
            return this;
        }

        MiniPage newPage = new MiniPage(pageId, newSize);
        for (int i = 0; i < metadata.size(); i++) {
            byte[] key = getKey(i);
            byte[] value = getValue(i);
            RecordType type = metadata.get(i).getType();
            newPage.insert(key, value, type);
        }

        return newPage;
    }

    public long getPageId() {
        return pageId;
    }

    public int getCurrentSize() {
        return currentSize;
    }

    public int getUsedSize() {
        return usedSize;
    }

    public int getRecordCount() {
        return recordCount;
    }

    public boolean isDirty() {
        return dirty;
    }

    public long getLastAccessTime() {
        return lastAccessTime;
    }

    @Override
    public String toString() {
        return String.format("MiniPage[id=%d, size=%d/%d, records=%d, dirty=%b]",
                pageId, usedSize, currentSize, recordCount, dirty);
    }
}
