package com.astryon.lte.core;

import com.astryon.lte.chunk.ChunkProcessor;
import com.astryon.lte.chunk.ChunkQueue;
import com.astryon.lte.config.LTEConfig;
import com.astryon.lte.gpu.DeviceScheduler;
import java.util.ArrayList;
import java.util.List;

/*
 * LTE worker pool (LTE 2.1).
 *
 * One to N threads drain the shared chunk queue. Sizing:
 *   "auto" -> min(4, max(1, cores / 4))
 *   explicit config always wins.
 *
 * Why a cap of 4: each GPU device is claimed exclusively while
 * processing (DeviceScheduler busy flags), so more workers than
 * devices adds no GPU parallelism; the extra threads only cover CPU
 * fallback throughput. Four is enough to saturate one fast GPU's
 * dispatch pipeline plus CPU overflow, without starving the server's
 * own thread pool.
 */
public class LTEWorkerPool {

    private static volatile LTEWorker[] workers = new LTEWorker[0];
    private static volatile int cpuWorkerCount;
    private static volatile int gpuWorkerCount;

    /**
     * Starts the configured number of worker threads. Idempotent:
     * calling twice does not double the pool.
     */
    public static synchronized void start() {

        List<LTEWorker> trackedWorkers = new ArrayList<>();
        int activeCpu = 0;
        int activeGpu = 0;
        for (LTEWorker worker : workers) {
            if (worker.isAlive()) {
                trackedWorkers.add(worker);
                if (worker.isRunning()) {
                    if (worker.workerBackend() == Backend.GPU) {
                        activeGpu++;
                    } else {
                        activeCpu++;
                    }
                }
            }
        }
        workers = trackedWorkers.toArray(new LTEWorker[0]);

        int cpuCount = cpuWorkerCount;
        int gpuCount = gpuWorkerCount;
        if (cpuCount + gpuCount == 0) {
            cpuCount = resolveWorkerCount();
            gpuCount = "cpu".equalsIgnoreCase(LTEConfig.backend)
                    ? 0 : DeviceScheduler.usableDeviceCount();
            if (LTEConfig.gpuDevice != null
                    && !"auto".equalsIgnoreCase(LTEConfig.gpuDevice)
                    && gpuCount > 0) {
                gpuCount = 1;
            }
        }
        if (activeCpu >= cpuCount && activeGpu >= gpuCount) {
            ChunkQueue.setAcceptingSubmissions(true);
            return;
        }
        cpuWorkerCount = cpuCount;
        gpuWorkerCount = gpuCount;
        LTEConfig.resolvedWorkerThreads = cpuCount + gpuCount;
        ChunkQueue.setAcceptingSubmissions(true);

        List<LTEWorker> pool = new ArrayList<>(workers.length + cpuCount + gpuCount);
        pool.addAll(List.of(workers));

        for (int i = activeCpu; i < cpuCount; i++) {

            LTEWorker w = new LTEWorker(
                    "LTE-CPU-Worker-" + i, Backend.CPU);

            w.setPriority(Thread.NORM_PRIORITY - 1);

            pool.add(w);
            w.start();
        }

        for (int i = activeGpu; i < gpuCount; i++) {
            LTEWorker w = new LTEWorker("LTE-GPU-Worker-" + i, Backend.GPU);
            w.setPriority(Thread.NORM_PRIORITY - 1);
            pool.add(w);
            w.start();
        }

        workers = pool.toArray(new LTEWorker[0]);
        com.astryon.lte.monitor.LTEStats.configureWorkerCounts(cpuCount, gpuCount);

        System.out.println("[LTE] Hybrid worker pool started: CPU workers="
                + cpuCount + ", GPU workers=" + gpuCount);
    }

    /** Signals every worker to exit and wakes them. */
    public static synchronized void shutdown() {

        ChunkQueue.setAcceptingSubmissions(false);

        for (LTEWorker w : workers) {
            w.shutdown();
        }

        com.astryon.lte.core.LTEWorker.wakeAll();

        long deadline = System.nanoTime() + 5_000_000_000L;
        boolean interrupted = false;
        for (LTEWorker w : workers) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                break;
            }
            try {
                long millis = Math.max(1L, remaining / 1_000_000L);
                w.join(millis);
            } catch (InterruptedException e) {
                interrupted = true;
                break;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }

        for (LTEWorker w : workers) {
            if (w.isAlive()) {
                System.err.println("[LTE] Worker did not stop before shutdown deadline: "
                        + w.getName());
            }
        }

        List<LTEWorker> stillAlive = new ArrayList<>();
        for (LTEWorker worker : workers) {
            if (worker.isAlive()) {
                stillAlive.add(worker);
            }
        }
        workers = stillAlive.toArray(new LTEWorker[0]);
        if (workers.length == 0) {
            cpuWorkerCount = 0;
            gpuWorkerCount = 0;
        }
    }

    public static int size() {
        return workers.length;
    }

    public static boolean hasLiveWorkers() {
        for (LTEWorker worker : workers) {
            if (worker.isAlive()) {
                return true;
            }
        }
        return false;
    }

    public static int cpuWorkerCount() {
        return cpuWorkerCount;
    }

    public static int gpuWorkerCount() {
        return gpuWorkerCount;
    }

    static LTEWorker[] workersSnapshot() {
        return workers.clone();
    }

    private static int resolveWorkerCount() {

        String cfg = LTEConfig.workerThreads;

        if (cfg == null || cfg.isBlank() || cfg.equals("auto")) {

            int cores = Runtime.getRuntime().availableProcessors();

            return Math.min(4, Math.max(1, cores / 4));
        }

        try {
            return Math.min(8,
                Math.max(1, Integer.parseInt(cfg.trim())));
        } catch (NumberFormatException e) {
            return 1;
        }
    }
}
