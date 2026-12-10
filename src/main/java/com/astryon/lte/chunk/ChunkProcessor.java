package com.astryon.lte.chunk;

import com.astryon.lte.config.LTEConfig;
import com.astryon.lte.core.Backend;
import com.astryon.lte.compute.LumenChunkComputeData;
import com.astryon.lte.generation.LTETerrainGenerator;
import com.astryon.lte.monitor.LTEStats;
import com.astryon.lte.terrain.TerrainProcessor;

/*
 * Consumes detached generated-height snapshots and derives read-only
 * surface diagnostics from separate CPU and GPU queues.
 *
 * LTE 2.1 changes:
 *   - The unconditional Thread.sleep(5) per chunk is gone. GPU chunks
 *     are already rate-limited by native dispatch; a fixed sleep only
 *     capped throughput at ~200 chunks/s.
 *   - Idle waiting uses a condition variable instead of polling:
 *     zero wakeups when there is no terrain work.
 */
public class ChunkProcessor {

    public static void process() {
        process(Backend.CPU);
        process(Backend.GPU);
    }

    public static void process(Backend workerBackend) {

        while (true) {

            ChunkTask task = ChunkQueue.getNextChunk(workerBackend);

            if (task == null) {
                break;
            }


            if (LTEConfig.verbose) {

                System.out.println(
                    "[LTE] Preparing chunk: "
                    + task.x
                    + ", "
                    + task.z
                );
            }


            TerrainResult result = null;
            Throwable failure = null;
            try {
                task.state = workerBackend == Backend.GPU
                        ? ChunkState.PROCESSING_GPU : ChunkState.PREPARING_CPU;
                long queueWaitNanos = Math.max(0L,
                        System.nanoTime() - task.enqueuedAtNanos);
                LTEStats.recordQueueLatency(queueWaitNanos);
                LumenChunkComputeData computeData =
                        new LumenChunkComputeData(task.data);

                boolean gpuProduced;
                long computeStarted = System.nanoTime();
                try {
                    gpuProduced = LTETerrainGenerator.generate(
                            computeData, task, workerBackend);
                } catch (Throwable workerFailure) {
                    System.err.println("[LTE] Worker analysis failed; retrying on CPU for chunk "
                            + task.x + ", " + task.z + ": " + workerFailure);
                    LTEStats.cpuWorkStarted();
                    long cpuStarted = System.nanoTime();
                    try {
                    TerrainProcessor.cpuProcess(computeData);
                    } finally {
                        LTEStats.cpuWorkFinished(System.nanoTime() - cpuStarted);
                    }
                    gpuProduced = false;
                }
                long computeNanos = System.nanoTime() - computeStarted;
                LTEStats.recordBackend(gpuProduced, computeNanos);
                if (task.assignedBackend == Backend.GPU && !gpuProduced) {
                    LTEStats.gpuFallback();
                }

                task.state = ChunkState.COMPUTED;
                result = new TerrainResult(task.x, task.z,
                        computeData.surfaceGradient, gpuProduced);
                LTEStats.recordSurfaceAnalysis(result);
                LTEStats.analysisCompleted(System.nanoTime() - task.createdAtNanos);
                task.state = ChunkState.COMPLETE;
                CompletedChunkCache.markCompleted(task.trackingKey());
            } catch (Throwable caught) {
                task.state = ChunkState.FAILED;
                System.err.println("[LTE] Terrain computation failed for chunk "
                        + task.x + ", " + task.z + ": " + caught);
                failure = caught;
            } finally {
                ChunkQueue.finishChunk(task);
            }

            if (failure != null) {
                task.fail(failure);
            } else {
                task.complete(result);
            }
        }

        /*
         * Drain loop returns to LTEWorker, which parks until new work
         * arrives - no timed polling anywhere.
         */
    }
}
