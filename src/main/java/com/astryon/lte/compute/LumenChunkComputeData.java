package com.astryon.lte.compute;

import com.astryon.lte.chunk.LTEChunkData;

/** Detached input and output for read-only surface analysis. */
public final class LumenChunkComputeData {
    public final int chunkX;
    public final int chunkZ;
    public final int[] heightmap;

    /** Per-column L1 height gradient; diagnostic only, never committed. */
    public final double[] surfaceGradient = new double[256];

    public boolean cpuProcessed;
    public boolean gpuProcessed;

    public LumenChunkComputeData(LTEChunkData data) {
        if (data == null || data.heightmap.length != 256) {
            throw new IllegalArgumentException("A chunk analysis requires 256 height samples");
        }
        this.chunkX = data.x;
        this.chunkZ = data.z;
        this.heightmap = data.heightmap;
    }

    public void markCPUComplete() {
        cpuProcessed = true;
    }

    public void markGPUComplete() {
        gpuProcessed = true;
    }
}
