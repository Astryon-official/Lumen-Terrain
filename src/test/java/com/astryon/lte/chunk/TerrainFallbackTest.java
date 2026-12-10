package com.astryon.lte.chunk;

import com.astryon.lte.config.LTEConfig;
import com.astryon.lte.generation.LTETerrainGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TerrainFallbackTest {
    private final List<ChunkTask> accepted = new ArrayList<>();
    private int previousCapacity = LTEConfig.maxQueueSize;

    @AfterEach
    void releaseQueueTasks() {
        ChunkTask queued;
        while ((queued = ChunkQueue.getNextChunk()) != null) {
            ChunkQueue.finishChunk(queued);
        }
        accepted.forEach(ChunkQueue::finishChunk);
        LTEConfig.maxQueueSize = previousCapacity;
    }

    @Test
    void queueCapacityRejectionUsesCpuForReadOnlyAnalysis() {
        LTEConfig.maxQueueSize = 16;
        for (int i = 0; i < 16; i++) {
            ChunkTask task = ChunkQueue.addChunk(new Object(), i, 20,
                    flatInput(i, 20));
            assertNotNull(task);
            accepted.add(task);
        }

        LTEChunkData rejectedInput = flatInput(100, 20);
        ChunkTask rejected = ChunkQueue.addChunk(new Object(),
                rejectedInput.x, rejectedInput.z, rejectedInput);
        assertNull(rejected, "the test must exercise actual bounded-queue rejection");

        TerrainResult result = LTETerrainGenerator.computeWithCpuFallback(
                rejectedInput, rejected);

        assertEquals(100, result.chunkX());
        assertEquals(20, result.chunkZ());
        assertFalse(result.gpuProduced());
        assertFlatGradient(result);
        assertEquals(16, ChunkQueue.getOutstandingCount(),
                "fallback computation must not release unrelated in-flight work");
    }

    @Test
    void workerFailureRetriesOnCpuWithoutPrematureCompletion() {
        LTEChunkData input = flatInput(-9, 4);
        ChunkTask task = ChunkQueue.addChunk(new Object(), input.x, input.z, input);
        assertNotNull(task);
        accepted.add(task);
        assertSame(task, ChunkQueue.getNextChunk());

        task.fail(new IllegalStateException("simulated worker failure"));
        TerrainResult result = LTETerrainGenerator.computeWithCpuFallback(input, task);

        assertFalse(result.gpuProduced());
        assertFlatGradient(result);
        assertEquals(1, ChunkQueue.getOutstandingCount(),
                "the task remains in flight until analysis completion is recorded");
        assertEquals(ChunkState.FAILED, task.state,
                "fallback computation alone must not report commit completion");
    }

    private static LTEChunkData flatInput(int x, int z) {
        LTEChunkData input = new LTEChunkData(x, z);
        java.util.Arrays.fill(input.heightmap, 64);
        return input;
    }

    private static void assertFlatGradient(TerrainResult result) {
        for (int i = 0; i < 256; i++) {
            assertEquals(0.0, result.gradientAt(i));
        }
    }
}
