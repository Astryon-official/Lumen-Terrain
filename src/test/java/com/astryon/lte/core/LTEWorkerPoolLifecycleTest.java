package com.astryon.lte.core;

import com.astryon.lte.chunk.ChunkQueue;
import com.astryon.lte.chunk.ChunkTask;
import com.astryon.lte.chunk.LTEChunkData;
import com.astryon.lte.config.LTEConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.*;

class LTEWorkerPoolLifecycleTest {
    private String previousBackend;
    private String previousWorkerThreads;
    private String previousGpuDevice;
    private final List<ChunkTask> tasks = new ArrayList<>();

    @BeforeEach
    void configureCpuWorker() {
        LTEWorkerPool.shutdown();
        ChunkQueue.setAcceptingSubmissions(true);
        previousBackend = LTEConfig.backend;
        previousWorkerThreads = LTEConfig.workerThreads;
        previousGpuDevice = LTEConfig.gpuDevice;
        LTEConfig.backend = "cpu";
        LTEConfig.workerThreads = "1";
        LTEConfig.gpuDevice = "auto";
    }

    @AfterEach
    void cleanUp() {
        LTEWorkerPool.shutdown();
        ChunkQueue.setAcceptingSubmissions(true);
        ChunkTask task;
        while ((task = ChunkQueue.getNextChunk()) != null) {
            ChunkQueue.finishChunk(task);
        }
        tasks.forEach(ChunkQueue::finishChunk);
        LTEConfig.backend = previousBackend;
        LTEConfig.workerThreads = previousWorkerThreads;
        LTEConfig.gpuDevice = previousGpuDevice;
    }

    @Test
    void startShutdownStartCreatesFreshWorkers() {
        LTEWorkerPool.start();
        LTEWorker[] first = LTEWorkerPool.workersSnapshot();
        assertEquals(1, first.length);
        assertTrue(LTEWorkerPool.hasLiveWorkers());

        LTEWorkerPool.shutdown();
        assertEquals(0, LTEWorkerPool.size());
        assertFalse(LTEWorkerPool.hasLiveWorkers());
        assertFalse(first[0].isAlive());

        LTEWorkerPool.start();
        LTEWorker[] second = LTEWorkerPool.workersSnapshot();
        assertEquals(1, second.length);
        assertNotSame(first[0], second[0]);
        assertTrue(second[0].isAlive());
    }

    @Test
    void repeatedStartDoesNotDuplicateWorkersAndRepeatedShutdownIsSafe() {
        LTEWorkerPool.start();
        LTEWorker[] first = LTEWorkerPool.workersSnapshot();
        LTEWorkerPool.start();

        assertEquals(1, LTEWorkerPool.size());
        assertSame(first[0], LTEWorkerPool.workersSnapshot()[0]);

        LTEWorkerPool.shutdown();
        LTEWorkerPool.shutdown();
        assertEquals(0, LTEWorkerPool.size());
    }

    @Test
    void startReplacesAnInterruptedWorker() throws Exception {
        LTEWorkerPool.start();
        LTEWorker interrupted = LTEWorkerPool.workersSnapshot()[0];
        interrupted.interrupt();
        interrupted.join(TimeUnit.SECONDS.toMillis(5));
        assertFalse(interrupted.isAlive(), "worker should exit when interrupted while idle");

        LTEWorkerPool.start();
        LTEWorker[] replacement = LTEWorkerPool.workersSnapshot();
        assertEquals(1, replacement.length);
        assertNotSame(interrupted, replacement[0]);
        assertTrue(replacement[0].isAlive());

        ChunkTask task = enqueueTask(901);
        assertNotNull(task.result().get(5, TimeUnit.SECONDS));
    }

    @Test
    void shutdownDrainsPendingTasksBeforeReturning() throws Exception {
        for (int i = 0; i < 24; i++) {
            assertNotNull(enqueueTask(1000 + i));
        }

        LTEWorkerPool.start();
        LTEWorkerPool.shutdown();

        for (ChunkTask task : tasks) {
            assertNotNull(task.result().get(1, TimeUnit.SECONDS));
        }
        assertEquals(0, ChunkQueue.getOutstandingCount());
        assertEquals(0, LTEWorkerPool.size());
    }

    @Test
    void shutdownRejectsSubmissionsThatWouldOtherwiseBeStranded() {
        LTEWorkerPool.start();
        LTEWorkerPool.shutdown();

        assertNull(enqueueTask(2001));
        assertEquals(0, ChunkQueue.getOutstandingCount());
    }

    @Test
    void concurrentStartAndShutdownCallsLeaveNoOrphanWorkers() throws Exception {
        int callers = 6;
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            Thread caller = new Thread(() -> {
                ready.countDown();
                try {
                    start.await();
                    LTEWorkerPool.start();
                    LTEWorkerPool.shutdown();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads.add(caller);
            caller.start();
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        for (Thread caller : threads) {
            caller.join(TimeUnit.SECONDS.toMillis(10));
            assertFalse(caller.isAlive());
        }
        LTEWorkerPool.shutdown();
        assertEquals(0, LTEWorkerPool.size());
        assertTrue(Arrays.stream(LTEWorkerPool.workersSnapshot())
                .noneMatch(Thread::isAlive));
    }

    private ChunkTask enqueueTask(int id) {
        LTEChunkData data = new LTEChunkData(id, -id);
        Arrays.fill(data.heightmap, 64);
        ChunkTask task = ChunkQueue.addChunk(
                new Object(), id, -id, data);
        if (task != null) {
            tasks.add(task);
        }
        return task;
    }
}
