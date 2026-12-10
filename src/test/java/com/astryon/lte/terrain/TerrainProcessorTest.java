package com.astryon.lte.terrain;

import com.astryon.lte.chunk.LTEChunkData;
import com.astryon.lte.compute.LumenChunkComputeData;
import com.astryon.lte.config.LTEConfig;
import com.astryon.lte.generation.LTETerrainGenerator;
import com.astryon.lte.monitor.LTEStats;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerrainProcessorTest {
    @Test
    void flatSurfaceProducesZeroReadOnlyGradient() {
        LTEChunkData input = new LTEChunkData(3, -7);
        java.util.Arrays.fill(input.heightmap, 64);
        LumenChunkComputeData first = new LumenChunkComputeData(input);
        LumenChunkComputeData second = new LumenChunkComputeData(input);

        TerrainProcessor.cpuProcess(first);
        TerrainProcessor.cpuProcess(second);

        assertArrayEquals(first.surfaceGradient, second.surfaceGradient);
        for (double gradient : first.surfaceGradient) assertEquals(0.0, gradient);
    }

    @Test
    void unevenSurfaceMatchesExactForwardNeighborReferenceIncludingEdges() {
        LTEChunkData input = new LTEChunkData(-2, 6);
        for (int i = 0; i < input.heightmap.length; i++) {
            input.heightmap[i] = -2048 + i * 16;
        }
        LumenChunkComputeData data = new LumenChunkComputeData(input);
        TerrainProcessor.cpuProcess(data);

        assertEquals(256, data.surfaceGradient.length);
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int index = z * 16 + x;
                int expected = 0;
                if (x < 15) expected += Math.abs(input.heightmap[index] - input.heightmap[index + 1]);
                if (z < 15) expected += Math.abs(input.heightmap[index] - input.heightmap[index + 16]);
                assertEquals(expected, data.surfaceGradient[index], "column " + x + "," + z);
            }
        }
    }

    @Test
    void gradientDoesNotOverflowAtIntegerHeightBoundaries() {
        LTEChunkData input = new LTEChunkData(0, 0);
        java.util.Arrays.fill(input.heightmap, Integer.MIN_VALUE);
        input.heightmap[1] = Integer.MAX_VALUE;
        input.heightmap[16] = Integer.MAX_VALUE;
        LumenChunkComputeData data = new LumenChunkComputeData(input);
        TerrainProcessor.cpuProcess(data);
        assertEquals(8_589_934_590.0, data.surfaceGradient[0]);
    }

    @Test
    void explicitCpuBackendDoesNotRouteToGpuAndReportsActualBackend() {
        String previous = LTEConfig.backend;
        long gpuBefore = LTEStats.GPU_DISPATCHES.get();
        long cpuBefore = LTEStats.CPU_ANALYSES.get();
        try {
            LTEConfig.backend = "cpu";
            LTEChunkData input = new LTEChunkData(0, 0);
            LumenChunkComputeData data = new LumenChunkComputeData(input);
            assertFalse(LTETerrainGenerator.generate(data));
            assertTrue(data.cpuProcessed);
            assertFalse(data.gpuProcessed);
            assertEquals(gpuBefore, LTEStats.GPU_DISPATCHES.get());
            assertEquals(cpuBefore + 1, LTEStats.CPU_ANALYSES.get());
            assertTrue(LTEStats.snapshot().contains("configured=cpu"));
            assertTrue(LTEStats.snapshot().contains("actual-gpu-dispatches="));
        } finally {
            LTEConfig.backend = previous;
        }
    }

    @Test
    void configuredGpuModeIsReportedSeparatelyWhenCpuFallbackRuns() {
        String previous = LTEConfig.backend;
        long gpuBefore = LTEStats.GPU_DISPATCHES.get();
        long cpuBefore = LTEStats.CPU_ANALYSES.get();
        try {
            LTEConfig.backend = "gpu";
            LTEChunkData input = new LTEChunkData(4, 5);
            LumenChunkComputeData data = new LumenChunkComputeData(input);

            boolean gpuProduced = LTETerrainGenerator.generate(data);

            assertFalse(gpuProduced, "the test runtime has no native device initialized");
            assertTrue(data.cpuProcessed);
            assertEquals(gpuBefore, LTEStats.GPU_DISPATCHES.get());
            assertEquals(cpuBefore + 1, LTEStats.CPU_ANALYSES.get());
            assertTrue(LTEStats.snapshot().contains("configured=gpu"));
            assertTrue(LTEStats.snapshot().contains("actual-gpu-dispatches=" + gpuBefore));
        } finally {
            LTEConfig.backend = previous;
        }
    }
}
