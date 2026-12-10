package com.astryon.lte.terrain;

import com.astryon.lte.chunk.LTEChunkData;

import net.minecraft.world.level.chunk.ChunkAccess;

/** Copies generated vanilla heights into an immutable worker input. */
public class TerrainAnalyzer {

    public static LTEChunkData analyze(ChunkAccess chunk) {
        LTEHeightmap map = HeightMapBuilder.build(chunk);
        LTEChunkData data = new LTEChunkData(chunk.getPos().x(), chunk.getPos().z());
        System.arraycopy(map.getFlat(), 0, data.heightmap, 0, 256);
        data.cpuPrepared = true;
        return data;
    }
}
