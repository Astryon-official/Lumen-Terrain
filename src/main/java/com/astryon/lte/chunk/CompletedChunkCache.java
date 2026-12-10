package com.astryon.lte.chunk;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/*
 * Tracks chunks whose read-only LTE surface analysis completed.
 *
 * Coordinate-only legacy callers use bounded FIFO eviction. Generated
 * chunks use weak identities so dimensions cannot collide and
 * collected chunks do not remain retained for the lifetime of the server.
 *
 * Packed coordinate keys avoid allocation in legacy coordinate queries.
 */
public class CompletedChunkCache {

    private static final int CAPACITY =
            Math.max(256,
                com.astryon.lte.config.LTEConfig.maxQueueSize * 8);

    private static final ConcurrentHashMap<Long, Boolean> completed =
            new ConcurrentHashMap<>(CAPACITY * 2);

    /** FIFO order for eviction; touched only by mark/remove paths. */
    private static final ArrayDeque<Long> ORDER = new ArrayDeque<>();

    /** Exact chunk instances prevent coordinate collisions across dimensions. */
    private static final Map<Object, Boolean> completedInstances =
            Collections.synchronizedMap(new WeakHashMap<>());


    private static long key(int x, int z) {
        return ((x & 0xFFFFFFFFL) << 32) | (z & 0xFFFFFFFFL);
    }


    public static synchronized void markCompleted(int x, int z) {

        Long k = key(x, z);

        if (completed.putIfAbsent(k, Boolean.TRUE) == null) {

            ORDER.addLast(k);

            while (ORDER.size() > CAPACITY) {

                Long oldest = ORDER.pollFirst();

                if (oldest != null) {
                    completed.remove(oldest);
                }
            }
        }
    }

    public static void markCompleted(Object chunkIdentity) {
        completedInstances.put(chunkIdentity, Boolean.TRUE);
    }

    public static boolean isCompleted(Object chunkIdentity) {
        return completedInstances.containsKey(chunkIdentity);
    }


    public static boolean isCompleted(int x, int z) {
        return completed.containsKey(key(x, z));
    }


    public static int getSize() {
        return completed.size();
    }
}
