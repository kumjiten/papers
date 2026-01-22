package org.coderush;

/**
 * Immutable snapshot of disk I/O statistics for monitoring and performance tuning.
 * 
 * WHY: Disk I/O is the bottleneck in database systems. Without metrics, we can't:
 * - Diagnose performance issues (is it slow reads or slow writes?)
 * - Tune configuration (batch size, thread count, cache size)
 * - Detect anomalies (sudden spike in I/O)
 * - Plan capacity (disk throughput limits)
 * - Optimize queries (which queries cause most I/O?)
 * 
 * HOW: Captures four fundamental I/O metrics:
 * 1. Operation counts (reads, writes)
 * 2. Data volumes (bytes read, bytes written)
 * 3. Derived metrics (throughput in MB/s)
 * 
 * METRICS EXPLAINED:
 * 
 * 1. totalReads (count):
 *    - Number of page read operations
 *    - Each read loads one page from disk
 *    - High count: Cache misses, scan-heavy workload
 *    - Low count: Good cache hit rate
 * 
 * 2. totalWrites (count):
 *    - Number of page write operations  
 *    - Each write persists one page to disk
 *    - High count: Write-heavy workload, frequent checkpoints
 *    - Low count: Read-mostly workload
 * 
 * 3. totalBytesRead (bytes):
 *    - Total data read from disk
 *    - Affected by page sizes (variable 64B-4KB)
 *    - Used to calculate read throughput
 * 
 * 4. totalBytesWritten (bytes):
 *    - Total data written to disk
 *    - Includes data + metadata + checkpoints
 *    - Used to calculate write throughput
 * 
 * DERIVED METRICS:
 * 
 * Read Throughput = totalBytesRead / elapsed_time
 * Write Throughput = totalBytesWritten / elapsed_time
 * 
 * Example: 100 MB read in 1 second = 100 MB/s throughput
 * 
 * USAGE PATTERNS:
 * 
 * 1. Performance Monitoring:
 * ```java
 * IOStats stats = diskManager.getStats();
 * System.out.printf("Read: %d ops, %.2f MB/s\n",
 *     stats.totalReads,
 *     stats.getReadThroughputMBps(durationNanos));
 * ```
 * 
 * 2. Bottleneck Detection:
 * ```java
 * if (stats.getWriteThroughputMBps(duration) < 10) {
 *     // Write throughput below 10 MB/s - disk bottleneck!
 *     alert("Slow disk writes detected");
 * }
 * ```
 * 
 * 3. Cache Effectiveness:
 * ```java
 * long totalOps = stats.totalReads + stats.totalWrites;
 * double readRatio = (double) stats.totalReads / totalOps;
 * // High read ratio (>80%) suggests cache misses
 * ```
 * 
 * TYPICAL VALUES:
 * - SSD: 500-3000 MB/s sequential, 10K-100K IOPS random
 * - HDD: 100-200 MB/s sequential, 100-200 IOPS random
 * - NVMe: 3000-7000 MB/s sequential, 100K-1M IOPS random
 * 
 * INTERPRETATION:
 * - Low throughput + high ops: Many small random I/Os (bad)
 * - High throughput + low ops: Few large sequential I/Os (good)
 * - High reads: Cache misses, need larger buffer pool
 * - High writes: Update-heavy, consider batch writes
 * 
 * TRADE-OFFS:
 * - Pro: Zero-overhead (collected in DiskIOManager already)
 * - Pro: Immutable snapshot (thread-safe, no locking)
 * - Pro: Simple metrics (easy to understand)
 * - Con: No latency percentiles (p50, p99)
 * - Con: No per-operation breakdown
 * - Con: No temporal granularity (cumulative only)
 * 
 * FUTURE ENHANCEMENTS:
 * - Latency histogram (track p50, p95, p99)
 * - Per-operation stats (checkpoint vs query I/O)
 * - Time-series (track changes over time)
 * - I/O queue depth metrics
 * 
 * Thread-safety: Immutable, inherently thread-safe.
 */
public class IOStats {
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
