package com.astryon.lte.chunk;

/** Immutable result of read-only surface analysis. */
public final class TerrainResult {
    public static final int COLUMN_COUNT = 16 * 16;

    private final int chunkX;
    private final int chunkZ;
    private final double[] surfaceGradient;
    private final boolean gpuProduced;

    public TerrainResult(int chunkX, int chunkZ, double[] surfaceGradient,
                         boolean gpuProduced) {
        if (surfaceGradient == null || surfaceGradient.length != COLUMN_COUNT) {
            throw new IllegalArgumentException("Surface analysis must contain 256 columns");
        }
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.surfaceGradient = surfaceGradient.clone();
        this.gpuProduced = gpuProduced;
    }

    public int chunkX() { return chunkX; }
    public int chunkZ() { return chunkZ; }
    public boolean gpuProduced() { return gpuProduced; }

    public double gradientAt(int index) {
        return surfaceGradient[index];
    }
}
