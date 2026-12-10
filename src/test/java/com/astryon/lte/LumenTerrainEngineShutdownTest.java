package com.astryon.lte;

import com.astryon.lte.config.LTEConfig;
import com.astryon.lte.chunk.ChunkQueue;
import com.astryon.lte.core.LTEWorkerPool;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class LumenTerrainEngineShutdownTest {
    @Test
    void stopsWorkersBeforeInvokingNativeCleanup() {
        LTEWorkerPool.shutdown();
        ChunkQueue.setAcceptingSubmissions(true);
        String previousBackend = LTEConfig.backend;
        String previousWorkerThreads = LTEConfig.workerThreads;
        String previousGpuDevice = LTEConfig.gpuDevice;
        try {
            LTEConfig.backend = "cpu";
            LTEConfig.workerThreads = "1";
            LTEConfig.gpuDevice = "auto";
            LTEWorkerPool.start();

            AtomicBoolean nativeCleanupCalled = new AtomicBoolean();
            assertTrue(LumenTerrainEngine.shutdownWorkersBeforeNative(() -> {
                assertFalse(LTEWorkerPool.hasLiveWorkers());
                nativeCleanupCalled.set(true);
            }));
            assertTrue(nativeCleanupCalled.get());
        } finally {
            LTEWorkerPool.shutdown();
            ChunkQueue.setAcceptingSubmissions(true);
            LTEConfig.backend = previousBackend;
            LTEConfig.workerThreads = previousWorkerThreads;
            LTEConfig.gpuDevice = previousGpuDevice;
        }
    }
}
