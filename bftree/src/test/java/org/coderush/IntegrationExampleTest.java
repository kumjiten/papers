package org.coderush;

import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

public class IntegrationExampleTest {

    @Test
    public void testBfTreeIntegration() throws Exception {
        System.out.println("=== Bf-Tree with Disk Persistence Example === ");
        // Create persistent buffer pool
        PersistentBufferPool pool = new PersistentBufferPool(
                100 * 1024 * 1024, // 100MB memory
                Paths.get("/tmp/bftree_data"), // Data directory
                4, // 4 I/O threads
                5000 // Checkpoint every 5 seconds
        );

        try {
            // Insert data
            System.out.println("Inserting 10,000 records...");
            long startTime = System.nanoTime();

            for (int i = 0; i < 10000; i++) {
                long pageId = i / 10; // 10 records per page

                MiniPage page = pool.loadPage(pageId);
                if (page == null) {
                    page = new MiniPage(pageId);
                }

                String key = String.format("key_%06d", i);
                String value = String.format("value_%06d", i);

                page.insert(key.getBytes(), value.getBytes(), RecordType.INSERT);
                pool.put(pageId, page);

                // Periodically persist
                if (i % 1000 == 0) {
                    pool.persistPage(page);
                }
            }

            long insertDuration = System.nanoTime() - startTime;
            System.out.printf("Insert completed in %.2f ms\n",
                    insertDuration / 1_000_000.0);

            // Query data
            System.out.println("Querying records...");
            startTime = System.nanoTime();
            int hitCount = 0;

            for (int i = 0; i < 1000; i++) {
                long pageId = i / 10;
                MiniPage page = pool.loadPage(pageId);

                if (page != null) {
                    String key = String.format("key_%06d", i);
                    byte[] value = page.get(key.getBytes());
                    if (value != null) {
                        hitCount++;
                    }
                }
            }

            long queryDuration = System.nanoTime() - startTime;
            System.out.printf("Query completed: %d hits in %.2f ms\n",
                    hitCount, queryDuration / 1_000_000.0);

            // Print statistics
            PersistentBufferPool.CombinedStats stats = pool.getCombinedStats();
            System.out.println("Final Statistics:");
            System.out.println(stats);

        } finally {
            pool.shutdown();
        }
    }
}
