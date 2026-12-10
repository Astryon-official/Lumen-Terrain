package com.astryon.lte.terrain;

import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/** Extracts dimension-aware world-generation heights in z-major order. */
public final class HeightMapBuilder {
    private HeightMapBuilder() {}

    public static LTEHeightmap build(ChunkAccess chunk) {
        int minHeight = Integer.MAX_VALUE;
        int maxHeight = Integer.MIN_VALUE;
        long totalHeight = 0;
        int[] heights = new int[256];
        int minY = chunk.getMinY();
        int maxY = minY + chunk.getHeight() - 1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        var surfacePredicate = Heightmap.Types.WORLD_SURFACE_WG.isOpaque();
        Heightmap existingSurface = null;
        Heightmap worldSurface = null;
        for (var entry : chunk.getHeightmaps()) {
            if (entry.getKey() == Heightmap.Types.WORLD_SURFACE_WG) {
                existingSurface = entry.getValue();
                break;
            }
            if (entry.getKey() == Heightmap.Types.WORLD_SURFACE) {
                worldSurface = entry.getValue();
            }
        }
        if (existingSurface == null) existingSurface = worldSurface;

        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                // ChunkAccess.getHeight lazily primes and stores a heightmap
                // when it is absent. Scan block states with the exact vanilla
                // WORLD_SURFACE_WG predicate so this diagnostic stays read-only.
                int height;
                if (existingSurface != null) {
                    height = existingSurface.getHighestTaken(x, z);
                } else {
                    height = minY - 1;
                    for (int y = maxY; y >= minY; y--) {
                        pos.set(chunk.getPos().getMinBlockX() + x, y,
                                chunk.getPos().getMinBlockZ() + z);
                        BlockState state = chunk.getBlockState(pos);
                        if (surfacePredicate.test(state)) {
                            height = y;
                            break;
                        }
                    }
                }
                int index = z * 16 + x;
                heights[index] = height;
                minHeight = Math.min(minHeight, height);
                maxHeight = Math.max(maxHeight, height);
                totalHeight += height;
            }
        }

        return new LTEHeightmap(heights, minHeight, maxHeight,
                totalHeight / 256.0);
    }
}
