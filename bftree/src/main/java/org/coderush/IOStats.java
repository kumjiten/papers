package org.coderush;

/**
 * I/O statistics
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
