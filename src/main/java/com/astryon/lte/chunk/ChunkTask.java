package com.astryon.lte.chunk;

import java.util.concurrent.CompletableFuture;
import com.astryon.lte.core.Backend;

public class ChunkTask {

    public final int x;
    public final int z;

    public volatile ChunkState state;

    /** Immutable generated-height snapshot; workers never access Minecraft chunks. */
    public final LTEChunkData data;
    public final long createdAtNanos = System.nanoTime();
    public final long enqueuedAtNanos = System.nanoTime();
    public final Backend assignedBackend;

    /** Identity of the generated chunk; used only for lifecycle tracking. */
    final Object trackingKey;

    private final CompletableFuture<TerrainResult> result =
            new CompletableFuture<>();

    public ChunkTask(
            int x, int z, LTEChunkData data, Object trackingKey,
            Backend assignedBackend) {

        this.x = x;
        this.z = z;

        this.state = ChunkState.QUEUED;

        this.data = data;
        this.trackingKey = trackingKey;
        this.assignedBackend = assignedBackend;

    }

    public CompletableFuture<TerrainResult> result() {
        return result;
    }

    public Object trackingKey() {
        return trackingKey;
    }

    void complete(TerrainResult value) {
        result.complete(value);
    }

    void fail(Throwable failure) {
        state = ChunkState.FAILED;
        result.completeExceptionally(failure);

    }
}
