package com.astryon.lte.terrain;

import com.astryon.lte.compute.LumenChunkComputeData;

/** CPU reference implementation for LTE's read-only surface diagnostics. */
public final class TerrainProcessor {
    private TerrainProcessor() {}

    /**
     * Produces the L1 height gradient against the +X and +Z columns in this
     * chunk. Values are exact integers representable by every supported GPU
     * float path for valid Minecraft build heights. They are never used to
     * change terrain.
     */
    public static void cpuProcess(LumenChunkComputeData data) {
        if (data == null || data.heightmap == null || data.heightmap.length != 256
                || data.surfaceGradient == null || data.surfaceGradient.length != 256) {
            throw new IllegalArgumentException("Surface analysis requires 256 input and output values");
        }

        for (int z = 0; z < 16; z++) {
            int row = z * 16;
            for (int x = 0; x < 16; x++) {
                int index = row + x;
                int current = data.heightmap[index];
                long gradient = 0;
                if (x < 15) {
                    gradient += Math.abs((long) current - data.heightmap[index + 1]);
                }
                if (z < 15) {
                    gradient += Math.abs((long) current - data.heightmap[index + 16]);
                }
                data.surfaceGradient[index] = gradient;
            }
        }

        data.markCPUComplete();
    }
}
