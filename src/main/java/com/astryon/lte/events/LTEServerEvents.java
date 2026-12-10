package com.astryon.lte.events;

import com.astryon.lte.core.LTEWorkerPool;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;

/*
 * Fabric lifecycle wiring.
 *
 * - SERVER_STOPPED: stops the LTE worker pool so dedicated servers
 *   shut down cleanly instead of hanging on live non-daemon threads.
 */
public class LTEServerEvents {

    public static void register() {

        ServerChunkEvents.CHUNK_GENERATE.register(
                TerrainGenerationObserver::onChunkGenerate);

        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {

            LTEWorkerPool.shutdown();

            System.out.println(com.astryon.lte.monitor.LTEStats.snapshot());

            System.out.println("[LTE] Worker pool stopped");

        });
    }
}
