package com.astryon.lte.chunk;

import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import com.astryon.lte.core.Backend;
import com.astryon.lte.core.HybridScheduler;

/*
 * Cross-thread chunk work queue (LTE 2.1).
 *
 * Producer: Fabric's generated-chunk callback, after vanilla generation.
 * Consumer:  LTE worker thread(s).
 *
 * Performance notes vs. the 2.0 implementation:
 *   - O(1) duplicate detection through the source chunk identity (the
 *     legacy coordinate-only overload uses a packed coordinate key).
 *   - Concurrent enqueue/dequeue (ConcurrentLinkedQueue) with a shared
 *     admission guard; shutdown can atomically stop new submissions.
 *   - Capacity covers queued and currently computed diagnostic work.
 */
public class ChunkQueue {

    private static final Queue<ChunkTask> cpuQueuedChunks =
            new ConcurrentLinkedQueue<>();
    private static final Queue<ChunkTask> gpuQueuedChunks =
            new ConcurrentLinkedQueue<>();

    /** Chunk identities remain tracked until read-only analysis finishes. */
    private static final ConcurrentHashMap<Object, Boolean> inFlight =
            new ConcurrentHashMap<>();

    private static final ReentrantReadWriteLock SUBMISSION_GATE =
            new ReentrantReadWriteLock();
    private static boolean acceptingSubmissions = true;

    /** Queued work, used by backend routing and worker wake-up. */
    private static final AtomicInteger CPU_QUEUED = new AtomicInteger();
    private static final AtomicInteger GPU_QUEUED = new AtomicInteger();

    /** All accepted work, including work already dequeued by a worker. */
    private static final AtomicInteger OUTSTANDING = new AtomicInteger();

    /** Log rate limiting. */
    private static volatile long lastDropLogMs = 0L;
    private static volatile long lastDupLogMs = 0L;
    private static final long LOG_INTERVAL_MS = 5000L;


    /*
     * Configurable via config/lte.properties (maxQueueSize).
     */
    private static int maxQueueSize() {
        return Math.max(16,
            com.astryon.lte.config.LTEConfig.maxQueueSize);
    }


    public static boolean addChunk(
            int chunkX,
            int chunkZ,
            LTEChunkData data
    ) {
        long coordinateKey = ((chunkX & 0xFFFFFFFFL) << 32)
                | (chunkZ & 0xFFFFFFFFL);
        return addChunk(Long.valueOf(coordinateKey), chunkX, chunkZ, data) != null;
    }

    /** Queues a chunk and returns its analysis ticket, or null on duplicate/full. */
    public static ChunkTask addChunk(
            Object trackingKey, int chunkX, int chunkZ, LTEChunkData data) {
        if (trackingKey == null || data == null) {
            throw new IllegalArgumentException("Chunk key and data are required");
        }

        SUBMISSION_GATE.readLock().lock();
        try {
            if (!acceptingSubmissions) {
                return null;
            }

            if (inFlight.putIfAbsent(trackingKey, Boolean.TRUE) != null) {
                logDuplicate();
                return null;
            }

            if (OUTSTANDING.incrementAndGet() > maxQueueSize()) {
                OUTSTANDING.decrementAndGet();
                inFlight.remove(trackingKey);
                logDrop();
                return null;
            }

            ProcessingChunkCache.add(chunkX, chunkZ);
            Backend backend = HybridScheduler.chooseBackend(
                    CPU_QUEUED.get(), GPU_QUEUED.get(),
                    com.astryon.lte.core.LTEWorkerPool.cpuWorkerCount(),
                    com.astryon.lte.core.LTEWorkerPool.gpuWorkerCount());
            ChunkTask task = new ChunkTask(
                    chunkX, chunkZ, data, trackingKey, backend);
            if (backend == Backend.GPU) {
                GPU_QUEUED.incrementAndGet();
                gpuQueuedChunks.add(task);
            } else {
                CPU_QUEUED.incrementAndGet();
                cpuQueuedChunks.add(task);
            }
            com.astryon.lte.core.LTEWorker.signal();
            return task;
        } finally {
            SUBMISSION_GATE.readLock().unlock();
        }
    }

    /** Opens or closes queue admission as the worker pool starts or stops. */
    public static void setAcceptingSubmissions(boolean accepting) {
        SUBMISSION_GATE.writeLock().lock();
        try {
            acceptingSubmissions = accepting;
        } finally {
            SUBMISSION_GATE.writeLock().unlock();
        }
    }

    static void resetAdmissionForTests() {
        setAcceptingSubmissions(true);
    }

    private static void logDrop() {
        long now = System.currentTimeMillis();
        if (now - lastDropLogMs >= LOG_INTERVAL_MS) {
            lastDropLogMs = now;
            System.out.println("[LTE] Async queue full (" + maxQueueSize()
                    + ") - computing this chunk inline");
        }
    }

    private static void logDuplicate() {
        long now = System.currentTimeMillis();
        if (now - lastDupLogMs >= LOG_INTERVAL_MS) {
            lastDupLogMs = now;
            System.out.println("[LTE] Skipping duplicate chunks");
        }
    }

    public static ChunkTask getNextChunk() {
        ChunkTask task = poll(cpuQueuedChunks, CPU_QUEUED);
        if (task != null) {
            return task;
        }
        return poll(gpuQueuedChunks, GPU_QUEUED);
    }

    public static ChunkTask getNextChunk(Backend backend) {
        return backend == Backend.GPU
                ? poll(gpuQueuedChunks, GPU_QUEUED)
                : poll(cpuQueuedChunks, CPU_QUEUED);
    }

    private static ChunkTask poll(Queue<ChunkTask> queue, AtomicInteger count) {
        ChunkTask task = queue.poll();
        if (task != null) {
            count.decrementAndGet();
        }
        return task;
    }

    /**
     * Releases a chunk after read-only worker processing finishes.
     * This prevents duplicate submissions while analysis is in progress.
     */
    public static void finishChunk(ChunkTask task) {
        if (task != null && inFlight.remove(task.trackingKey) != null) {
            ProcessingChunkCache.remove(task.x, task.z);
            OUTSTANDING.decrementAndGet();
        }
    }

    public static boolean contains(Object trackingKey) {
        return inFlight.containsKey(trackingKey);
    }

    /** Coordinate-only lookup for prediction hints; not used for commit tracking. */
    public static boolean contains(int chunkX, int chunkZ) {
        return ProcessingChunkCache.contains(chunkX, chunkZ);
    }


    public static int getSize() {
        return CPU_QUEUED.get() + GPU_QUEUED.get();
    }

    public static int getSize(Backend backend) {
        return backend == Backend.GPU ? GPU_QUEUED.get() : CPU_QUEUED.get();
    }

    public static int getOutstandingCount() {
        return OUTSTANDING.get();
    }
}
