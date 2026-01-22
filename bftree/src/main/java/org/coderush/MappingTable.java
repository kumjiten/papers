package org.coderush;


import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Mapping table for logical page ID to physical address translation
 */
public class MappingTable {

    private static class MappingEntry {
        private volatile long physicalAddress;
        private final ReadWriteLock lock;

        public MappingEntry(long physicalAddress) {
            this.physicalAddress = physicalAddress;
            this.lock = new ReentrantReadWriteLock();
        }

        public long getPhysicalAddress() {
            return physicalAddress;
        }

        public void setPhysicalAddress(long address) {
            this.physicalAddress = address;
        }

        public ReadWriteLock getLock() {
            return lock;
        }
    }

    private final ConcurrentHashMap<Long, MappingEntry> table;

    public MappingTable() {
        this.table = new ConcurrentHashMap<>();
    }

    public long getPhysicalAddress(long pageId) {
        MappingEntry entry = table.get(pageId);
        return entry != null ? entry.getPhysicalAddress() : 0;
    }

    public void updatePhysicalAddress(long pageId, long newAddress) {
        MappingEntry entry = table.computeIfAbsent(pageId,
                id -> new MappingEntry(newAddress));
        entry.setPhysicalAddress(newAddress);
    }

    public void lockRead(long pageId) {
        MappingEntry entry = table.get(pageId);
        if (entry != null) {
            entry.getLock().readLock().lock();
        }
    }

    public void unlockRead(long pageId) {
        MappingEntry entry = table.get(pageId);
        if (entry != null) {
            entry.getLock().readLock().unlock();
        }
    }

    public void lockWrite(long pageId) {
        MappingEntry entry = table.get(pageId);
        if (entry != null) {
            entry.getLock().writeLock().lock();
        }
    }

    public void unlockWrite(long pageId) {
        MappingEntry entry = table.get(pageId);
        if (entry != null) {
            entry.getLock().writeLock().unlock();
        }
    }

    public void remove(long pageId) {
        table.remove(pageId);
    }

    public int size() {
        return table.size();
    }
}
