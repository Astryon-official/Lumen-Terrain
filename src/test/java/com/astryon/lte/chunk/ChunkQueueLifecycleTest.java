package com.astryon.lte.chunk;

import com.astryon.lte.config.LTEConfig;
import com.astryon.lte.core.LTEWorker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ChunkQueueLifecycleTest {
    private final List<ChunkTask> accepted = new ArrayList<>();

    @AfterEach
    void drainQueue() {
        ChunkTask task;
        while ((task = ChunkQueue.getNextChunk()) != null) ChunkQueue.finishChunk(task);
        accepted.forEach(ChunkQueue::finishChunk);
        LTEConfig.maxQueueSize = 512;
    }

    @Test
    void tracksTaskThroughAnalysisAndAllowsRetryAfterFailure() {
        LTEConfig.maxQueueSize = 16;
        Object key = new Object();
        ChunkTask first = ChunkQueue.addChunk(key, 1, 2, new LTEChunkData(1, 2));
        assertNotNull(first);
        accepted.add(first);

        assertSame(first, ChunkQueue.getNextChunk());
        assertEquals(0, ChunkQueue.getSize());
        assertEquals(1, ChunkQueue.getOutstandingCount());
        assertNull(ChunkQueue.addChunk(key, 1, 2, new LTEChunkData(1, 2)));

        first.fail(new IllegalStateException("test analysis failure"));
        assertThrows(java.util.concurrent.CompletionException.class,
                () -> first.result().join());
        assertEquals(ChunkState.FAILED, first.state);
        assertFalse(CompletedChunkCache.isCompleted(key));
        assertEquals(1, ChunkQueue.getOutstandingCount());

        ChunkQueue.finishChunk(first);
        assertEquals(0, ChunkQueue.getOutstandingCount());
        ChunkTask retry = ChunkQueue.addChunk(key, 1, 2, new LTEChunkData(1, 2));
        assertNotNull(retry);
        accepted.add(retry);
    }

    @Test
    void concurrentProducersRespectOutstandingCapacity() throws Exception {
        LTEConfig.maxQueueSize = 48;
        int producers = 8;
        int each = 32;
        ExecutorService pool = Executors.newFixedThreadPool(producers);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(producers);
        AtomicInteger acceptedCount = new AtomicInteger();

        for (int p = 0; p < producers; p++) {
            int producer = p;
            pool.execute(() -> {
                try {
                    start.await();
                    for (int i = 0; i < each; i++) {
                        ChunkTask task = ChunkQueue.addChunk(
                                new Object(), producer * each + i, producer,
                                new LTEChunkData(producer * each + i, producer));
                        if (task != null) {
                            synchronized (accepted) { accepted.add(task); }
                            acceptedCount.incrementAndGet();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS));
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        assertTrue(acceptedCount.get() <= 48);
        assertEquals(acceptedCount.get(), ChunkQueue.getOutstandingCount());
    }

    @Test
    void duplicateChunkIdentityIsSuppressedUntilAnalysisFinish() {
        Object key = new Object();
        ChunkTask task = ChunkQueue.addChunk(key, -4, 9, new LTEChunkData(-4, 9));
        assertNotNull(task);
        accepted.add(task);
        assertNull(ChunkQueue.addChunk(key, -4, 9, new LTEChunkData(-4, 9)));
        assertEquals(1, ChunkQueue.getOutstandingCount());
        ChunkQueue.finishChunk(task);
        accepted.remove(task);
        ChunkTask retry = ChunkQueue.addChunk(key, -4, 9, new LTEChunkData(-4, 9));
        assertNotNull(retry);
        accepted.add(retry);
    }

    @Test
    void workerMarksAnalysisCompleteAndReleasesInFlightState() throws Exception {
        String previousBackend = LTEConfig.backend;
        LTEConfig.backend = "cpu";
        Object key = new Object();
        LTEWorker worker = new LTEWorker("LTE-test-worker");
        worker.setDaemon(true);
        worker.start();
        ChunkTask task = null;
        try {
            LTEChunkData input = new LTEChunkData(7, -3);
            java.util.Arrays.fill(input.heightmap, 64);
            task = ChunkQueue.addChunk(key, 7, -3, input);
            assertNotNull(task);
            accepted.add(task);

            TerrainResult result = task.result().get(5, TimeUnit.SECONDS);
            assertEquals(7, result.chunkX());
            assertEquals(-3, result.chunkZ());
            assertEquals(0.0, result.gradientAt(0));
            assertEquals(ChunkState.COMPLETE, task.state);
            assertTrue(CompletedChunkCache.isCompleted(key));
            assertEquals(0, ChunkQueue.getOutstandingCount());
        } finally {
            worker.shutdown();
            worker.join(5000);
            LTEConfig.backend = previousBackend;
        }
        assertFalse(worker.isAlive());
    }
}
