package com.astryon.lte.events;

import com.astryon.lte.chunk.ChunkQueue;
import com.astryon.lte.chunk.ChunkTask;
import com.astryon.lte.chunk.CompletedChunkCache;
import com.astryon.lte.chunk.LTEChunkData;
import com.astryon.lte.chunk.TerrainResult;
import com.astryon.lte.generation.LTETerrainGenerator;
import com.astryon.lte.monitor.LTEStats;
import com.astryon.lte.terrain.TerrainAnalyzer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;

/** Observes completed vanilla chunks and schedules detached, read-only analysis. */
public final class TerrainGenerationObserver {
    private TerrainGenerationObserver() {}

    public static void onChunkLoad(
            ServerLevel world, LevelChunk chunk, boolean generated) {
        if (generated) {
            onChunkGenerate(world, chunk);
        }
    }

    public static void onChunkGenerate(ServerLevel world, LevelChunk chunk) {
        if (CompletedChunkCache.isCompleted(chunk) || ChunkQueue.contains(chunk)) {
            return;
        }
        LTEStats.generatedChunkObserved();

        long started = System.nanoTime();
        try {
            LTEChunkData input = TerrainAnalyzer.analyze(chunk);
            ChunkTask task = ChunkQueue.addChunk(
                    chunk, input.x, input.z, input);

            if (task != null) {
                return;
            }

            // Queue pressure never drops diagnostics or changes generated terrain.
            if (CompletedChunkCache.isCompleted(chunk) || ChunkQueue.contains(chunk)) {
                return;
            }
            LTEStats.queueFullCpuFallback();
            TerrainResult cpuResult = LTETerrainGenerator.computeWithCpuFallback(input, null);
            LTEStats.recordSurfaceAnalysis(cpuResult);
            LTEStats.analysisCompleted(System.nanoTime() - started);
            CompletedChunkCache.markCompleted(chunk);
        } catch (Throwable failure) {
            // Diagnostics must never make a successfully generated chunk fail.
            System.err.println("[LTE] Read-only analysis failed for generated chunk "
                    + chunk.getPos() + ": " + failure);
        }
    }
}
