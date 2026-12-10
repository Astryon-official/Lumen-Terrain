package com.astryon.lte.generation;

import com.astryon.lte.chunk.ChunkState;
import com.astryon.lte.chunk.ChunkTask;
import com.astryon.lte.chunk.LTEChunkData;
import com.astryon.lte.chunk.TerrainResult;
import com.astryon.lte.compute.LumenChunkComputeData;
import com.astryon.lte.core.Backend;
import com.astryon.lte.gpu.DeviceScheduler;
import com.astryon.lte.gpu.LTENative;
import com.astryon.lte.terrain.TerrainProcessor;

public class LTETerrainGenerator {

    private LTETerrainGenerator() {
    }

    /**
     * Main LTE surface-analysis entry point.
     *
     * Standalone calls default to CPU. Queued work carries its assigned
     * backend from HybridScheduler and is consumed by that backend's workers.
     */
    public static boolean generate(
            LumenChunkComputeData data
    ) {
        return generate(data, null, Backend.CPU);
    }

    public static boolean generate(
            LumenChunkComputeData data,
            ChunkTask task
    ) {
        return generate(data, task,
                task == null ? Backend.CPU : task.assignedBackend);
    }

    public static boolean generate(
            LumenChunkComputeData data,
            ChunkTask task,
            Backend workerBackend) {
        long started = System.nanoTime();
        if (task != null) {
            task.state = workerBackend == Backend.GPU
                    ? ChunkState.PROCESSING_GPU : ChunkState.PROCESSING_CPU;
        }

        boolean gpuUsed = false;
        if (workerBackend == Backend.GPU
                && LTENative.isLoaded()
                && DeviceScheduler.isInitialized()
                && DeviceScheduler.usableDeviceCount() > 0) {
            gpuUsed = generateGPU(data);
        } else {
            if (workerBackend == Backend.GPU) {
                System.out.println("[LTE] Assigned GPU work to CPU fallback: "
                        + "no usable OpenCL device");
            }
            generateCpuFallback(data);
        }

        // Direct calls used by small diagnostics/tests do not pass through a
        // ChunkProcessor, so record their actual producer here.
        if (task == null) {
            com.astryon.lte.monitor.LTEStats.recordBackend(
                    gpuUsed, System.nanoTime() - started);
        }
        return gpuUsed;
    }


    /**
     * CPU surface-analysis backend.
     */
    public static void generateCpuFallback(
            LumenChunkComputeData data
    ) {
        long started = System.nanoTime();
        com.astryon.lte.monitor.LTEStats.cpuWorkStarted();
        try {
            TerrainProcessor.cpuProcess(data);
        } finally {
            com.astryon.lte.monitor.LTEStats.cpuWorkFinished(
                    System.nanoTime() - started);
        }
    }

    /**
     * Returns a worker result, falling back to the deterministic CPU path when
     * the bounded queue rejected the task or asynchronous computation failed.
     * This result is diagnostic data only. It is never committed to Minecraft
     * world state; successful analysis may be recorded independently of chunk
     * generation and completion tracking.
     */
    public static TerrainResult computeWithCpuFallback(
            LTEChunkData input,
            ChunkTask task
    ) {
        if (task == null) {
            return computeCpuResult(input);
        }

        try {
            return task.result().join();
        } catch (RuntimeException computeFailure) {
            System.err.println("[LTE] Worker computation failed; retrying on CPU for "
                    + input.x + ", " + input.z + ": " + computeFailure);
            return computeCpuResult(input);
        }
    }

    private static TerrainResult computeCpuResult(LTEChunkData input) {
        LumenChunkComputeData computeData = new LumenChunkComputeData(input);
        generateCpuFallback(computeData);
        com.astryon.lte.monitor.LTEStats.recordBackend(false, 0L);
        return new TerrainResult(input.x, input.z,
                computeData.surfaceGradient, false);
    }


    /**
     * GPU surface-analysis backend.
     *
     * Dispatches to one healthy device via the scheduler; on failure
     * the scheduler has already rotated through every usable device,
     * so this falls back to CPU directly and quietly. A pinned device
     * (config gpuDevice=N) is tried exclusively while it works.
     *
     * @return true when a GPU produced the output, false on CPU path
     */
    private static boolean generateGPU(
            LumenChunkComputeData data
    ) {

        try {

            /*
             * Write into the detached diagnostics buffer. It is not a
             * Minecraft chunk buffer and is never committed to world state.
             */
            boolean gpuDone =
                    DeviceScheduler.processWithFailover(
                            data.chunkX,
                            data.chunkZ,
                            data.heightmap,
                            data.surfaceGradient
                    );

            if (!gpuDone) {
                TerrainProcessor.cpuProcess(data);
                return false;
            }

            data.markGPUComplete();
            return true;

        } catch (Throwable e) {

            /* A native/JNI failure must stay inside LTE's worker path. */
            System.out.println(
                    "[LTE] GPU dispatch error (falling back to CPU): "
                            + e.getMessage()
            );

            TerrainProcessor.cpuProcess(data);
            return false;
        }
    }

}
