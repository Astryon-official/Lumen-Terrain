package com.astryon.lte.core;

import com.astryon.lte.benchmark.LTEBenchmark;
import com.astryon.lte.config.LTEConfig;
import com.astryon.lte.gpu.DeviceScheduler;
import com.astryon.lte.monitor.LTEStats;

/** Routes independent read-only analysis tasks to dedicated CPU or GPU queues. */
public final class HybridScheduler {
    private static final double GPU_PREFERENCE = 4.0;
    private static final double MAX_GPU_SHARE = 0.80;
    private static final double MIN_GPU_SHARE = 0.01;

    private static double gpuCredit;
    private static boolean initialGpuProbeAssigned;

    private HybridScheduler() {}

    /** Called once per new task while queue admission is being serialized. */
    public static synchronized Backend chooseBackend(
            int cpuQueued, int gpuQueued, int cpuWorkers, int gpuWorkers) {
        String configured = LTEConfig.backend == null
                ? LTEConfig.BACKEND_AUTO : LTEConfig.backend.toLowerCase();
        if ("cpu".equals(configured) || DeviceScheduler.usableDeviceCount() == 0
                || gpuWorkers <= 0) {
            return Backend.CPU;
        }

        // Explicit GPU mode means GPU is preferred, while CPU remains a
        // separately scheduled resource and receives the remaining work.
        if ("gpu".equals(configured) && !initialGpuProbeAssigned) {
            initialGpuProbeAssigned = true;
            return Backend.GPU;
        }

        double cpuRate = LTEStats.cpuRateEstimate(LTEBenchmark.cpuScore);
        double gpuRate = LTEStats.gpuRateEstimate(DeviceScheduler.aggregateScore());
        if (cpuRate <= 0 && gpuRate <= 0) {
            cpuRate = 1;
            gpuRate = 1;
        } else if (cpuRate <= 0) {
            cpuRate = gpuRate;
        } else if (gpuRate <= 0) {
            gpuRate = cpuRate;
        }

        return routeForCapacity(cpuRate, gpuRate, cpuQueued, gpuQueued,
                cpuWorkers, gpuWorkers, "gpu".equals(configured), true);
    }

    /** Deterministic policy seam: routing does not dispatch or fake backend work. */
    public static synchronized Backend routeForCapacity(
            double cpuRate, double gpuRate, int cpuQueued, int gpuQueued,
            int cpuWorkers, int gpuWorkers, boolean gpuPreferred,
            boolean gpuAvailable) {
        if (!gpuAvailable || gpuWorkers <= 0) return Backend.CPU;
        if (cpuRate <= 0 && gpuRate <= 0) {
            cpuRate = 1;
            gpuRate = 1;
        } else if (cpuRate <= 0) {
            cpuRate = gpuRate;
        } else if (gpuRate <= 0) {
            gpuRate = cpuRate;
        }
        double share = gpuRate / (cpuRate + gpuRate);
        if (gpuPreferred) share = Math.min(MAX_GPU_SHARE, share * GPU_PREFERENCE);
        double cpuLoad = (cpuQueued + LTEStats.cpuActiveWork())
                / (double) Math.max(1, cpuWorkers);
        double gpuLoad = (gpuQueued + DeviceScheduler.activeDeviceCount())
                / (double) Math.max(1, gpuWorkers);
        double pressure = (cpuLoad - gpuLoad) / (cpuLoad + gpuLoad + 1.0);
        share = Math.max(MIN_GPU_SHARE,
                Math.min(MAX_GPU_SHARE, share + 0.20 * pressure));
        gpuCredit += share;
        if (gpuCredit >= 1.0) {
            gpuCredit -= 1.0;
            return Backend.GPU;
        }
        return Backend.CPU;
    }

    public static synchronized void resetForTests() {
        gpuCredit = 0;
        initialGpuProbeAssigned = false;
    }
}
