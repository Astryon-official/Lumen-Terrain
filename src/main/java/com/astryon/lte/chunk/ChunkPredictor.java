package com.astryon.lte.chunk;

import net.minecraft.server.level.ServerPlayer;

/**
 * Legacy player prediction hook. Coordinate-only predictions have no
 * Minecraft chunk snapshot to commit to, so this stays inactive until LTE
 * has a supported pre-generation result contract.
 */
@Deprecated
public class ChunkPredictor {


    public static void predictPlayer(ServerPlayer player) {
        // Intentionally does not enqueue heightless pseudo-tasks.
    }
}
