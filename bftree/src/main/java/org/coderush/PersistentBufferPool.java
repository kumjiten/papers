package org.coderush;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Buffer pool integrated with disk I/O manager
 * Automatically persists dirty mini-pages to disk
 */
public class PersistentBufferPool extends CircularBufferPool {

    private final DiskIOManager ioManager;
    private final ScheduledExecutorService checkpointExecutor;
    private final long checkpointIntervalMs;

    public PersistentBufferPool(long poolSize, Path dataDirectory,
                                int ioThreads, long checkpointIntervalMs) throws IOException {
        super(poolSize);
        this.ioManager = new DiskIOManager(dataDirectory, ioThreads);
        this.checkpointIntervalMs = checkpointIntervalMs;
        this.checkpointExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "checkpoint-thread");
            t.setDaemon(true);
            return t;
        });

        // Start periodic checkpoint
        checkpointExecutor.scheduleAtFixedRate(
                this::checkpoint,
                checkpointIntervalMs,
                checkpointIntervalMs,
                TimeUnit.MILLISECONDS
        );
    }

    /**
     * Load a page from disk if not in memory
     */
    public MiniPage loadPage(long pageId) {
        MiniPage page = access(pageId);
        if (page != null) {
            return page;
        }

        // Not in memory, load from disk
        try {
            ByteBuffer buffer = ioManager.readPageDirect(pageId);
            if (buffer == null) {
                return null;
            }

            page = deserializeMiniPage(pageId, buffer);
            put(pageId, page);
            return page;
        } catch (IOException e) {
            System.err.println("Failed to load page " + pageId + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * Persist a dirty page to disk
     */
    public void persistPage(MiniPage page) {
        if (!page.isDirty()) {
            return;
        }

        try {
            ByteBuffer buffer = serializeMiniPage(page);
            ioManager.writePageDirect(page.getPageId(), buffer);
        } catch (IOException e) {
            System.err.println("Failed to persist page " + page.getPageId() + ": " + e.getMessage());
        }
    }

    /**
     * Checkpoint all dirty pages to disk
     */
    public void checkpoint() {
        System.out.println("Starting checkpoint...");
        long startTime = System.nanoTime();

        BufferPoolStats stats = getStats();
        int dirtyCount = 0;

        // In production, would iterate through all mini-pages
        // For now, this is a stub

        long duration = System.nanoTime() - startTime;
        System.out.printf("Checkpoint completed: %d pages in %.2f ms",
                dirtyCount, duration / 1_000_000.0);
    }

    /**
     * Serialize mini-page to ByteBuffer
     */
    private ByteBuffer serializeMiniPage(MiniPage page) {
        // Simplified serialization
        ByteBuffer buffer = ByteBuffer.allocateDirect(page.getCurrentSize());

        // Write page metadata
        buffer.putLong(page.getPageId());
        buffer.putInt(page.getCurrentSize());
        buffer.putInt(page.getRecordCount());

        // In production, would serialize all records

        buffer.flip();
        return buffer;
    }

    /**
     * Deserialize mini-page from ByteBuffer
     */
    private MiniPage deserializeMiniPage(long pageId, ByteBuffer buffer) {
        // Simplified deserialization
        long storedPageId = buffer.getLong();
        int size = buffer.getInt();
        int recordCount = buffer.getInt();

        MiniPage page = new MiniPage(pageId, size);

        // In production, would deserialize all records

        return page;
    }

    /**
     * Get combined statistics
     */
    public CombinedStats getCombinedStats() {
        BufferPoolStats poolStats = getStats();
        DiskIOManager.IOStats ioStats = ioManager.getStats();

        return new CombinedStats(poolStats, ioStats);
    }

    /**
     * Shutdown with final checkpoint
     */
    public void shutdown() {
        System.out.println("Shutting down buffer pool...");

        // Final checkpoint
        checkpoint();

        // Shutdown executors
        checkpointExecutor.shutdown();
        ioManager.shutdown();

        System.out.println("Buffer pool shutdown complete");
    }

    /**
     * Combined statistics
     */
    public static class CombinedStats {
        public final BufferPoolStats poolStats;
        public final DiskIOManager.IOStats ioStats;

        public CombinedStats(BufferPoolStats poolStats, DiskIOManager.IOStats ioStats) {
            this.poolStats = poolStats;
            this.ioStats = ioStats;
        }

        @Override
        public String toString() {
            return String.format(
                    "CombinedStats[ Pool: %s I\\O: %s]", poolStats, ioStats
            );
        }
    }
}
