package com.astryon.lte.monitor;

import java.util.concurrent.atomic.AtomicLong;
import com.astryon.lte.config.LTEConfig;
import com.astryon.lte.benchmark.LTEBenchmark;
import java.util.Locale;
import com.astryon.lte.chunk.TerrainResult;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAdder;

/*
 * Global chunk statistics (LTE 2.1).
 *
 * Lock-free: relaxed AtomicLong adds on the hot path, safe under any
 * number of concurrent worker threads. Supersedes the 2.0
 * synchronized implementation and the duplicated LTEProfiler.
 */
public final class LTEStats {

    private static final long STATS_STARTED_NANOS = System.nanoTime();

    private static final AtomicLong CHUNKS = new AtomicLong();
    private static final AtomicLong TOTAL_NS = new AtomicLong();
    private static final AtomicLong QUEUE_WAIT_NS = new AtomicLong();
    private static final AtomicLong QUEUE_WAIT_COUNT = new AtomicLong();
    private static final AtomicLong MAX_QUEUE_WAIT_NS = new AtomicLong();
    private static final AtomicLong CPU_WORK_NS = new AtomicLong();
    private static final AtomicLong CPU_WORK_COUNT = new AtomicLong();
    private static final AtomicLong GPU_WORK_NS = new AtomicLong();
    private static final AtomicLong GPU_WORK_COUNT = new AtomicLong();
    private static final AtomicLong CPU_ACTIVE = new AtomicLong();
    private static final AtomicLong GPU_FALLBACKS = new AtomicLong();
    private static final AtomicLong QUEUE_FULL_CPU_FALLBACKS = new AtomicLong();
    private static final AtomicLong CPU_GPU_OVERLAPS = new AtomicLong();
    private static volatile int cpuWorkers = 1;
    private static volatile int gpuWorkers;

    /** Slow-path counters for periodic status output. */
    public static final AtomicLong GENERATED_CHUNKS_OBSERVED = new AtomicLong();
    public static final AtomicLong GPU_DISPATCHES = new AtomicLong();
    public static final AtomicLong CPU_ANALYSES = new AtomicLong();
    private static final DoubleAdder GRADIENT_TOTAL = new DoubleAdder();
    private static final LongAdder GRADIENT_COLUMNS = new LongAdder();

    private LTEStats() {
    }

    /**
     * Records one completed read-only surface analysis.
     *
     * @param timeNanos analysis elapsed time
     */
    public static void analysisCompleted(long timeNanos) {

        CHUNKS.incrementAndGet();
        TOTAL_NS.addAndGet(timeNanos);
    }

    /** Records which backend actually produced a chunk. */
    public static void recordBackend(boolean gpu) {
        recordBackend(gpu, 0L);
    }

    public static void recordBackend(boolean gpu, long elapsedNanos) {
        if (gpu) {
            GPU_DISPATCHES.incrementAndGet();
            GPU_WORK_COUNT.incrementAndGet();
            GPU_WORK_NS.addAndGet(Math.max(0L, elapsedNanos));
        } else {
            CPU_ANALYSES.incrementAndGet();
        }
    }

    public static void configureWorkerCounts(int cpu, int gpu) {
        cpuWorkers = Math.max(0, cpu);
        gpuWorkers = Math.max(0, gpu);
    }

    public static void cpuWorkStarted() {
        CPU_ACTIVE.incrementAndGet();
        if (com.astryon.lte.gpu.DeviceScheduler.activeDeviceCount() > 0) {
            CPU_GPU_OVERLAPS.incrementAndGet();
        }
    }

    public static void cpuWorkFinished(long elapsedNanos) {
        CPU_ACTIVE.decrementAndGet();
        CPU_WORK_COUNT.incrementAndGet();
        CPU_WORK_NS.addAndGet(Math.max(0L, elapsedNanos));
    }

    public static void gpuFallback() {
        GPU_FALLBACKS.incrementAndGet();
    }

    public static void gpuWorkStarted() {
        if (CPU_ACTIVE.get() > 0) CPU_GPU_OVERLAPS.incrementAndGet();
    }

    public static void queueFullCpuFallback() {
        QUEUE_FULL_CPU_FALLBACKS.incrementAndGet();
    }

    public static long cpuActiveWork() {
        return CPU_ACTIVE.get();
    }

    public static void recordQueueLatency(long elapsedNanos) {
        long value = Math.max(0L, elapsedNanos);
        QUEUE_WAIT_NS.addAndGet(value);
        QUEUE_WAIT_COUNT.incrementAndGet();
        MAX_QUEUE_WAIT_NS.accumulateAndGet(value, Math::max);
    }

    /** Uses measured JVM throughput once sampled; otherwise the native benchmark. */
    public static double cpuRateEstimate(long benchmarkScore) {
        long count = CPU_WORK_COUNT.get();
        long nanos = CPU_WORK_NS.get();
        if (count >= 4 && nanos > 0) {
            return count * 1_000_000_000.0 / nanos;
        }
        return Math.max(0L, benchmarkScore);
    }

    public static double gpuRateEstimate(long benchmarkScore) {
        long count = GPU_WORK_COUNT.get();
        long nanos = GPU_WORK_NS.get();
        if (count >= 4 && nanos > 0) {
            return count * 1_000_000_000.0 / nanos;
        }
        return Math.max(0L, benchmarkScore);
    }

    public static void generatedChunkObserved() {
        GENERATED_CHUNKS_OBSERVED.incrementAndGet();
    }

    public static void recordSurfaceAnalysis(TerrainResult result) {
        if (result == null) throw new IllegalArgumentException("Surface result is required");
        long total = 0;
        for (int i = 0; i < TerrainResult.COLUMN_COUNT; i++) {
            double gradient = result.gradientAt(i);
            if (!Double.isFinite(gradient) || gradient < 0 || gradient != Math.rint(gradient)) {
                throw new IllegalArgumentException("Invalid surface gradient: " + gradient);
            }
            total += (long) gradient;
        }
        GRADIENT_TOTAL.add(total);
        GRADIENT_COLUMNS.add(TerrainResult.COLUMN_COUNT);
    }

    /** Configured mode is separate from these counters of successful work. */
    public static String backendModeDescription() {
        String configured = LTEConfig.backend == null
                ? LTEConfig.BACKEND_AUTO : LTEConfig.backend.toLowerCase(Locale.ROOT);
        if (LTEConfig.BACKEND_AUTO.equals(configured)) {
            return "configured=auto, policy=hybrid, cpu-score=" + LTEBenchmark.cpuScore
                    + ", gpu-score=" + com.astryon.lte.gpu.DeviceScheduler.aggregateScore()
                    + ", usable-gpus=" + com.astryon.lte.gpu.DeviceScheduler.usableDeviceCount();
        }
        String policy = "cpu".equals(configured) ? "CPU-only" : "GPU-preferred-hybrid";
        return "configured=" + configured + ", policy=" + policy
                + ", usable-gpus=" + com.astryon.lte.gpu.DeviceScheduler.usableDeviceCount();
    }

    public static long getChunksCompleted() {
        return CHUNKS.get();
    }

    /** Average processing time in nanoseconds, 0 when empty. */
    public static long getAverageTimeNanos() {

        long chunks = CHUNKS.get();

        if (chunks == 0) {
            return 0;
        }

        return TOTAL_NS.get() / chunks;
    }

    /** Multi-line summary for status output. */
    public static String snapshot() {
        long columns = GRADIENT_COLUMNS.sum();
        double meanGradient = columns == 0 ? 0 : GRADIENT_TOTAL.sum() / columns;
        long queueSamples = QUEUE_WAIT_COUNT.get();
        double averageQueueMs = queueSamples == 0 ? 0
                : QUEUE_WAIT_NS.get() / (double) queueSamples / 1_000_000.0;
        double elapsedNanos = Math.max(1L, System.nanoTime() - STATS_STARTED_NANOS);
        double cpuLoad = Math.min(100.0, CPU_WORK_NS.get() * 100.0
                / (elapsedNanos * Math.max(1, cpuWorkers)));
        double hostLoad = hostCpuLoadPercent();
        return "[LTE] stats: " + backendModeDescription()
                + " generated-chunks-observed=" + GENERATED_CHUNKS_OBSERVED.get()
                + " surface-analyses=" + CHUNKS.get()
                + " avg=" + getAverageTimeNanos() / 1_000_000.0 + "ms"
                + " cpu-worker-util=" + cpuLoad + "%"
                + " cpu-workers-active=" + CPU_ACTIVE.get()
                + " host-cpu-load=" + hostLoad + "%"
                + " cpu-throughput=" + rate(CPU_WORK_COUNT.get(), CPU_WORK_NS.get()) + "/s"
                + " gpu-throughput=" + rate(GPU_WORK_COUNT.get(), GPU_WORK_NS.get()) + "/s"
                + " queue-latency-avg=" + averageQueueMs + "ms"
                + " queue-latency-max=" + MAX_QUEUE_WAIT_NS.get() / 1_000_000.0 + "ms"
                + " actual-gpu-dispatches=" + GPU_DISPATCHES.get()
                + " actual-cpu-analyses=" + CPU_ANALYSES.get()
                + " gpu-fallbacks=" + GPU_FALLBACKS.get()
                + " queue-full-cpu-fallbacks=" + QUEUE_FULL_CPU_FALLBACKS.get()
                + " cpu-gpu-overlap-tasks=" + CPU_GPU_OVERLAPS.get()
                + " workers(cpu=" + cpuWorkers + ",gpu=" + gpuWorkers + ")"
                + " " + com.astryon.lte.gpu.DeviceScheduler.telemetrySnapshot()
                + " mean-surface-gradient=" + meanGradient;
    }

    private static double rate(long count, long nanos) {
        return count == 0 || nanos == 0 ? 0 : count * 1_000_000_000.0 / nanos;
    }

    private static double hostCpuLoadPercent() {
        java.lang.management.OperatingSystemMXBean bean =
                java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        if (bean instanceof com.sun.management.OperatingSystemMXBean extended) {
            double load = extended.getCpuLoad();
            if (Double.isFinite(load) && load >= 0) return load * 100.0;
        }
        return -1.0;
    }
}
