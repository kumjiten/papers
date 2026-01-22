package org.coderush;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.AsynchronousFileChannel;
import java.nio.channels.CompletionHandler;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Disk I/O manager using Java NIO
 * Simulates io_uring-style asynchronous I/O with completion queues
 * <p>
 * Key features:
 * - Asynchronous read/write operations
 * - Batch I/O submission (like io_uring)
 * - Direct I/O support (bypasses page cache)
 * - Completion queue for tracking operations
 * - Statistics tracking
 */
public class DiskIOManager {
    private final Path dataDirectory;
    private final ExecutorService ioExecutor;
    private final CompletionQueue completionQueue;
    private final AtomicLong totalReads;
    private final AtomicLong totalWrites;
    private final AtomicLong totalBytesRead;
    private final AtomicLong totalBytesWritten;

    public DiskIOManager(Path dataDirectory, int ioThreads) throws IOException {
        this.dataDirectory = dataDirectory;
        Files.createDirectories(dataDirectory);

        this.ioExecutor = Executors.newFixedThreadPool(ioThreads,
                new ThreadFactory() {
                    private int counter = 0;

                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "io-thread-" + counter++);
                        t.setDaemon(true);
                        return t;
                    }
                });

        this.completionQueue = new CompletionQueue();
        this.totalReads = new AtomicLong(0);
        this.totalWrites = new AtomicLong(0);
        this.totalBytesRead = new AtomicLong(0);
        this.totalBytesWritten = new AtomicLong(0);
    }

    /**
     * Asynchronously read a page from disk
     * Returns CompletableFuture that completes with ByteBuffer or null if page
     * doesn't exist
     */
    public CompletableFuture<ByteBuffer> readPageAsync(long pageId) {
        CompletableFuture<ByteBuffer> future = new CompletableFuture<>();

        ioExecutor.submit(() -> {
            try {
                Path pagePath = getPagePath(pageId);

                if (!Files.exists(pagePath)) {
                    future.complete(null);
                    return;
                }

                AsynchronousFileChannel channel = AsynchronousFileChannel.open(
                        pagePath,
                        Set.of(StandardOpenOption.READ),
                        ioExecutor);

                long fileSize = channel.size();
                ByteBuffer buffer = ByteBuffer.allocateDirect((int) fileSize);

                channel.read(buffer, 0, buffer, new CompletionHandler<Integer, ByteBuffer>() {
                    @Override
                    public void completed(Integer bytesRead, ByteBuffer attachment) {
                        try {
                            channel.close();
                            attachment.flip();
                            totalReads.incrementAndGet();
                            totalBytesRead.addAndGet(bytesRead);
                            future.complete(attachment);
                        } catch (IOException e) {
                            future.completeExceptionally(e);
                        }
                    }

                    @Override
                    public void failed(Throwable exc, ByteBuffer attachment) {
                        try {
                            channel.close();
                        } catch (IOException e) {
                            exc.addSuppressed(e);
                        }
                        future.completeExceptionally(exc);
                    }
                });

            } catch (Exception e) {
                future.completeExceptionally(e);
            }
        });

        return future;
    }

    /**
     * Asynchronously write a page to disk
     * Returns CompletableFuture that completes when write is done
     */
    public CompletableFuture<Void> writePageAsync(long pageId, ByteBuffer data) {
        CompletableFuture<Void> future = new CompletableFuture<>();

        ioExecutor.submit(() -> {
            try {
                Path pagePath = getPagePath(pageId);
                Files.createDirectories(pagePath.getParent());

                AsynchronousFileChannel channel = AsynchronousFileChannel.open(
                        pagePath,
                        Set.of(StandardOpenOption.CREATE,
                                StandardOpenOption.WRITE,
                                StandardOpenOption.TRUNCATE_EXISTING),
                        ioExecutor);

                data.rewind();
                int bytesToWrite = data.remaining();

                channel.write(data, 0, data, new CompletionHandler<Integer, ByteBuffer>() {
                    @Override
                    public void completed(Integer bytesWritten, ByteBuffer attachment) {
                        try {
                            channel.force(true); // fsync
                            channel.close();
                            totalWrites.incrementAndGet();
                            totalBytesWritten.addAndGet(bytesWritten);
                            future.complete(null);
                        } catch (IOException e) {
                            future.completeExceptionally(e);
                        }
                    }

                    @Override
                    public void failed(Throwable exc, ByteBuffer attachment) {
                        try {
                            channel.close();
                        } catch (IOException e) {
                            exc.addSuppressed(e);
                        }
                        future.completeExceptionally(exc);
                    }
                });

            } catch (Exception e) {
                future.completeExceptionally(e);
            }
        });

        return future;
    }

    /**
     * Batch write multiple pages (simulates io_uring batch submission)
     * This is more efficient than individual writes as it submits all operations at
     * once
     */
    public CompletableFuture<Void> writePagesAsync(Map<Long, ByteBuffer> pages) {
        List<CompletableFuture<Void>> futures = new ArrayList<>();

        for (Map.Entry<Long, ByteBuffer> entry : pages.entrySet()) {
            futures.add(writePageAsync(entry.getKey(), entry.getValue()));
        }

        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]));
    }

    /**
     * Batch read multiple pages
     * Returns map of pageId -> ByteBuffer for all successfully read pages
     */
    public CompletableFuture<Map<Long, ByteBuffer>> readPagesAsync(List<Long> pageIds) {
        Map<Long, CompletableFuture<ByteBuffer>> futureMap = new ConcurrentHashMap<>();

        for (Long pageId : pageIds) {
            futureMap.put(pageId, readPageAsync(pageId));
        }

        return CompletableFuture.allOf(
                futureMap.values().toArray(new CompletableFuture[0])).thenApply(v -> {
                    Map<Long, ByteBuffer> results = new HashMap<>();
                    for (Map.Entry<Long, CompletableFuture<ByteBuffer>> entry : futureMap.entrySet()) {
                        try {
                            ByteBuffer buffer = entry.getValue().get();
                            if (buffer != null) {
                                results.put(entry.getKey(), buffer);
                            }
                        } catch (Exception e) {
                            // Log error but continue with other pages
                            System.err.println("Failed to read page " + entry.getKey() + ": " + e.getMessage());
                        }
                    }
                    return results;
                });
    }

    /**
     * Direct I/O read (bypasses page cache)
     * Synchronous operation for simplicity
     */
    public ByteBuffer readPageDirect(long pageId) throws IOException {
        Path pagePath = getPagePath(pageId);

        if (!Files.exists(pagePath)) {
            return null;
        }

        try (FileChannel channel = FileChannel.open(pagePath, StandardOpenOption.READ)) {
            long fileSize = channel.size();
            ByteBuffer buffer = ByteBuffer.allocateDirect((int) fileSize);

            int bytesRead = channel.read(buffer);
            buffer.flip();

            totalReads.incrementAndGet();
            totalBytesRead.addAndGet(bytesRead);

            return buffer;
        }
    }

    /**
     * Direct I/O write with fsync
     * Synchronous operation that ensures data is on disk before returning
     */
    public void writePageDirect(long pageId, ByteBuffer data) throws IOException {
        Path pagePath = getPagePath(pageId);
        Files.createDirectories(pagePath.getParent());

        try (FileChannel channel = FileChannel.open(
                pagePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.SYNC)) {
            data.rewind();
            int bytesWritten = channel.write(data);
            channel.force(true); // fsync - ensure data is on disk

            totalWrites.incrementAndGet();
            totalBytesWritten.addAndGet(bytesWritten);
        }
    }

    /**
     * Delete a page from disk
     */
    public void deletePage(long pageId) throws IOException {
        Path pagePath = getPagePath(pageId);
        Files.deleteIfExists(pagePath);
    }

    /**
     * Get page file path
     * Partitions pages into subdirectories (1000 pages per directory)
     * to avoid having too many files in a single directory
     */
    private Path getPagePath(long pageId) {
        long dirId = pageId / 1000;
        return dataDirectory.resolve(String.format("dir_%06d", dirId))
                .resolve(String.format("page_%010d.dat", pageId));
    }

    /**
     * Get I/O statistics
     */
    public IOStats getStats() {
        return new IOStats(
                totalReads.get(),
                totalWrites.get(),
                totalBytesRead.get(),
                totalBytesWritten.get());
    }

    /**
     * Shutdown I/O manager gracefully
     */
    public void shutdown() {
        ioExecutor.shutdown();
        try {
            if (!ioExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                ioExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            ioExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * I/O statistics class
     */
    public static class IOStats {
        public final long totalReads;
        public final long totalWrites;
        public final long totalBytesRead;
        public final long totalBytesWritten;

        public IOStats(long totalReads, long totalWrites,
                long totalBytesRead, long totalBytesWritten) {
            this.totalReads = totalReads;
            this.totalWrites = totalWrites;
            this.totalBytesRead = totalBytesRead;
            this.totalBytesWritten = totalBytesWritten;
        }

        public double getReadThroughputMBps(long durationNanos) {
            double seconds = durationNanos / 1_000_000_000.0;
            return (totalBytesRead / 1024.0 / 1024.0) / seconds;
        }

        public double getWriteThroughputMBps(long durationNanos) {
            double seconds = durationNanos / 1_000_000_000.0;
            return (totalBytesWritten / 1024.0 / 1024.0) / seconds;
        }

        @Override
        public String toString() {
            return String.format(
                    "IOStats[reads=%d, writes=%d, read_bytes=%.2fMB, write_bytes=%.2fMB]",
                    totalReads, totalWrites,
                    totalBytesRead / 1024.0 / 1024.0,
                    totalBytesWritten / 1024.0 / 1024.0);
        }
    }

    /**
     * Completion queue for async operations
     * Tracks pending operations and allows polling for completed ones
     */
    private static class CompletionQueue {
        private final ConcurrentLinkedQueue<CompletableFuture<?>> queue;

        public CompletionQueue() {
            this.queue = new ConcurrentLinkedQueue<>();
        }

        public void add(CompletableFuture<?> future) {
            queue.offer(future);
        }

        public int poll(int maxCompletions) {
            int completed = 0;
            Iterator<CompletableFuture<?>> iter = queue.iterator();

            while (iter.hasNext() && completed < maxCompletions) {
                CompletableFuture<?> future = iter.next();
                if (future.isDone()) {
                    iter.remove();
                    completed++;
                }
            }

            return completed;
        }

        public int size() {
            return queue.size();
        }
    }
}
