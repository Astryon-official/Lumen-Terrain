package com.astryon.lte.gpu;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.astryon.lte.monitor.DeviceTelemetry;

/*
 * Multi-GPU work scheduler.
 *
 * Owns the device table and all dispatch decisions:
 *   - Smooth weighted rotation across healthy devices using measured
 *     per-device benchmark throughput.
 *   - Optional exclusion of devices at least 25% below the fastest
 *     usable device when allowSlowDevices is disabled.
 *   - Automatic failover: null from one device -> try next -> CPU.
 *   - Health tracking with cooldown so a broken device is retried at
 *     most once per cooldown window instead of every chunk.
 *
 * Thread-safety contract:
 *   One thread owns one device AT A TIME via claimDevice(). Two
 *   threads never share a native queue concurrently.
 */
public final class DeviceScheduler {

    private DeviceScheduler() {
    }

    record DeviceCandidate(int nativeIndex, String name, long benchmarkScore) {}

    @FunctionalInterface
    interface DeviceProcessor {
        double[] process(int x, int z, int deviceIndex, int[] heightmap);
    }

    /** Retry cadence for unhealthy devices, milliseconds. */
    private static final long COOLDOWN_MS = 5000L;

    /**
     * If the fastest device beats another by this factor or more,
     * the slower one gets proportionally less work instead of an
     * equal share.
     */
    private static final double WEIGHT_GAP = 1.25;

    private static final class Slot {
        final int index;
        final String name;

        /** Volatile: read on hot path without locking. */
        volatile boolean usable = true;

        /** Nanotime of the earliest retry for an unusable device. */
        volatile long retryAtNanos = 0L;

        /**
         * Busy flag: a device processes one chunk at a time (one host
         * thread owns its OpenCL queue). Acquire/release with CAS.
         */
        final java.util.concurrent.atomic.AtomicBoolean busy =
                new java.util.concurrent.atomic.AtomicBoolean(false);

        Slot(int index, String name) {
            this.index = index;
            this.name = name;
        }
    }

    private static volatile Slot[] slots = new Slot[0];
    private static volatile long[] weights = new long[0];
    private static volatile double[] schedulingCredits = new double[0];

    /**
     * When config gpuDevice=N is set, all GPU work goes to device N
     * only (-1 = auto rotation across healthy devices).
     */
    private static volatile int pinnedDevice = -1;

    /**
     * False when allowSlowDevices=false: devices far below the best
     * score are excluded from rotation instead of getting fewer chunks.
     */
    private static volatile boolean weightedRotation = true;

    /**
     * Round-robin cursor. fetch-and-add keeps concurrent claims fair:
     * each thread scans from a different offset, no lock needed.
     */
    private static final AtomicInteger CURSOR = new AtomicInteger(0);

    /** Nanotime of the most recent dispatch (any device). */
    public static final AtomicLong LAST_ACTIVITY_NS = new AtomicLong();

    /** Minimum interval between periodic status lines, milliseconds. */
    private static final long STATUS_INTERVAL_MS = 60_000L;

    /** Last time the activity-gated status line was emitted. */
    private static volatile long lastStatusMs = 0L;

    private static volatile boolean initialized = false;
    private static volatile long initializedAtNanos = System.nanoTime();

    /**
     * Builds the device table after LTENative.load(). Safe to call
     * repeatedly; re-runs re-enumerate (driver hotplug scenario).
     */
    public static synchronized void initialize() {

        if (!LTENative.isLoaded() || !LTENative.isGPURuntimeAvailable()) {
            slots = new Slot[0];
            weights = new long[0];
            initialized = true;
            initializedAtNanos = System.nanoTime();
            System.out.println("[LTE] No OpenCL devices - CPU-only mode");
            return;
        }

        int count = LTENative.getDeviceCount();
        List<DeviceCandidate> candidates = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {

            String name = "device " + i;
            try {
                String[][] info = LTENative.getDeviceInfo();
                if (info != null && i < info.length && info[i] != null) {
                    name = info[i][0];
                }
            } catch (Throwable ignored) {
                // name stays generic; never fail init over cosmetics
            }

            long score = 0;
            try {
                score = LTENative.benchmarkDevice(i);
            } catch (Throwable t) {
                System.out.println(
                        "[LTE] Benchmark failed for " + name
                                + " - excluded from GPU scheduling");
                continue;
            }

            if (score <= 0) {
                /*
                 * Cannot process terrain at all - NOT schedulable.
                 * Excluded from the slot table entirely so no pass
                 * can ever send it work (its weight would be 0 and
                 * usable=true would otherwise admit overflow).
                 */
                System.out.println(
                        "[LTE] Device not usable - excluded: " + name);
                continue;
            }

            candidates.add(new DeviceCandidate(i, name, score));
            System.out.println("[LTE] GPU ready: " + name
                    + " (" + score + " chunks/s)");
        }

        configureDevices(candidates, count,
                com.astryon.lte.config.LTEConfig.gpuDevice,
                com.astryon.lte.config.LTEConfig.allowSlowDevices);
        initialized = true;
        initializedAtNanos = System.nanoTime();
    }

    private static void configureDevices(
            List<DeviceCandidate> candidates,
            int nativeDeviceCount,
            String configuredPin,
            boolean allowSlowDevices) {
        List<Slot> configuredSlots = new ArrayList<>(candidates.size());
        long[] configuredWeights = new long[nativeDeviceCount];
        for (DeviceCandidate candidate : candidates) {
            if (candidate.nativeIndex() < 0
                    || candidate.nativeIndex() >= nativeDeviceCount
                    || candidate.benchmarkScore() <= 0) {
                continue;
            }
            configuredSlots.add(new Slot(candidate.nativeIndex(), candidate.name()));
            configuredWeights[candidate.nativeIndex()] = candidate.benchmarkScore();
        }

        slots = configuredSlots.toArray(new Slot[0]);
        weights = configuredWeights;
        schedulingCredits = new double[nativeDeviceCount];
        DeviceTelemetry.ensureSize(slots.length);

        pinnedDevice = -1;
        if (configuredPin != null && !configuredPin.isBlank()
                && !"auto".equalsIgnoreCase(configuredPin)) {
            try {
                int nativeIndex = Integer.parseInt(configuredPin.trim());
                boolean available = false;
                for (Slot slot : slots) {
                    if (slot.index == nativeIndex) {
                        available = true;
                        break;
                    }
                }
                if (available) {
                    pinnedDevice = nativeIndex;
                    System.out.println("[LTE] GPU work pinned to device " + nativeIndex);
                } else {
                    System.out.println("[LTE] gpuDevice=" + configuredPin
                            + " is not schedulable - rotating across usable devices");
                }
            } catch (NumberFormatException e) {
                System.out.println("[LTE] Invalid gpuDevice='" + configuredPin
                        + "' - rotating across all devices");
            }
        }
        weightedRotation = allowSlowDevices;
        CURSOR.set(0);
    }

    public static boolean isInitialized() {
        return initialized;
    }

    /** Number of schedulable devices (may be 0). */
    public static int usableDeviceCount() {
        return usableDeviceCount(System.nanoTime());
    }

    static int usableDeviceCount(long nowNanos) {
        Slot[] snapshot = slots;
        int n = 0;
        for (Slot s : snapshot) {
            if (isEligibleForDispatch(s, nowNanos)) {
                n++;
            }
        }
        return n;
    }

    public static long aggregateScore() {
        return aggregateScore(System.nanoTime());
    }

    static long aggregateScore(long nowNanos) {
        long total = 0;
        Slot[] snapshot = slots;
        long[] scoreSnapshot = weights;
        for (Slot slot : snapshot) {
            if (isEligibleForDispatch(slot, nowNanos)
                    && slot.index < scoreSnapshot.length) {
                total += Math.max(0L, scoreSnapshot[slot.index]);
            }
        }
        return total;
    }

    public static int activeDeviceCount() {
        int active = 0;
        for (Slot slot : slots) if (slot.busy.get()) active++;
        return active;
    }

    public static String telemetrySnapshot() {
        Slot[] snapshot = slots;
        if (snapshot.length == 0) return "gpu-devices=none";
        double elapsed = Math.max(1.0,
                (System.nanoTime() - initializedAtNanos) / 1_000_000_000.0);
        StringBuilder result = new StringBuilder("gpu-device-telemetry=[");
        for (int i = 0; i < snapshot.length; i++) {
            Slot slot = snapshot[i];
            if (i > 0) result.append(';');
            long busy = DeviceTelemetry.busyNanos(i);
            long dispatches = DeviceTelemetry.dispatchCount(i);
            double throughput = busy == 0 ? 0
                    : dispatches * 1_000_000_000.0 / busy;
            double averageDispatchMs = dispatches == 0 ? 0
                    : busy / (double) dispatches / 1_000_000.0;
            double utilization = Math.min(100.0, busy / (elapsed * 1_000_000_000.0) * 100.0);
            result.append("dev").append(slot.index).append(':').append(slot.name)
                    .append("{active=").append(slot.busy.get())
                    .append(",util=").append(utilization).append('%')
                    .append(",dispatches=").append(dispatches)
                    .append(",failures=").append(DeviceTelemetry.failureCount(i))
                    .append(",throughput=").append(throughput).append("/s")
                    .append(",avg-dispatch=").append(averageDispatchMs).append("ms")
                    .append(",score=").append(slot.index < weights.length ? weights[slot.index] : 0)
                    .append('}');
        }
        return result.append(']').toString();
    }

    /**
     * Reports a completed (or failed) dispatch. Called from
     * dispatchTo after each attempt.
     */
    public static void report(int deviceIndex, boolean success) {
        Slot[] snapshot = slots;
        for (Slot s : snapshot) {
            if (s.index == deviceIndex) {
                if (!success) {
                    s.usable = false;
                    s.retryAtNanos =
                            System.nanoTime() + COOLDOWN_MS * 1_000_000L;
                } else {
                    s.usable = true;
                }
                return;
            }
        }
    }

    /**
     * Full pipeline execution with throughput-weighted device selection
     * and failover to other eligible devices before CPU fallback.
     *
     * Returns true when a GPU produced the result, false when CPU did.
     */
    public static boolean processWithFailover(
            int x, int z, int[] heightmap,
            double[] output
    ) {
        return processWithFailover(x, z, heightmap, output,
                LTENative::gpuProcessTerrain);
    }

    static boolean processWithFailover(
            int x, int z, int[] heightmap,
            double[] output,
            DeviceProcessor processor
    ) {
        Slot[] snapshot = slots;
        int n = snapshot.length;

        if (n == 0 || !initialized) {
            return false;
        }

        /*
         * Pinned mode: exactly one device, still honoring the busy
         * flag so two workers cannot share its native queue.
         */
        int pin = pinnedDevice;
        if (pin >= 0) {
            Slot pinned = null;
            for (Slot cand : snapshot) {
                if (cand.index == pin) {
                    pinned = cand;
                    break;
                }
            }
            if (pinned == null) {
                return false;
            }
            long t = System.nanoTime();
            if (!tryAcquire(pinned, t)) {
                DeviceTelemetry.GPU_TO_CPU_FAILOVERS.incrementAndGet();
                return false;
            }
            boolean ok = dispatchTo(pinned, x, z, heightmap, output, processor);
            pinned.busy.set(false);
            if (!ok) {
                DeviceTelemetry.GPU_TO_CPU_FAILOVERS.incrementAndGet();
            }
            return ok;
        }

        long now = System.nanoTime();
        Integer[] order = weightedDeviceOrder(snapshot, now);
        if (order.length == 0) {
            DeviceTelemetry.GPU_TO_CPU_FAILOVERS.incrementAndGet();
            return false;
        }

        long best = 0;
        for (Slot slot : snapshot) {
            if (slot.usable && weights[slot.index] > best) {
                best = weights[slot.index];
            }
        }
        long tierThreshold = (long) (best / WEIGHT_GAP);

        for (Integer idx : order) {
            Slot s = snapshot[idx];
            if (!tryAcquire(s, now)) {
                continue;
            }
            boolean ok;
            try {
                ok = dispatchTo(s, x, z, heightmap, output, processor);
            } finally {
                s.busy.set(false);
            }
            if (ok) {
                if (weights[s.index] < tierThreshold) {
                    DeviceTelemetry.OVERFLOW_DISPATCHES.incrementAndGet();
                }
                return true;
            }
            now = System.nanoTime();   // cooldown may have been set
        }

        DeviceTelemetry.GPU_TO_CPU_FAILOVERS.incrementAndGet();
        LAST_ACTIVITY_NS.set(System.nanoTime());

        return false;
    }

    private static synchronized Integer[] weightedDeviceOrder(
            Slot[] snapshot, long nowNanos) {
        List<Integer> eligible = new ArrayList<>();
        long best = 0;
        for (int i = 0; i < snapshot.length; i++) {
            Slot slot = snapshot[i];
            if (isEligibleForDispatch(slot, nowNanos)
                    && weights[slot.index] > 0) {
                eligible.add(i);
                best = Math.max(best, weights[slot.index]);
            }
        }
        if (eligible.isEmpty()) {
            return new Integer[0];
        }

        long tierThreshold = (long) (best / WEIGHT_GAP);
        if (!weightedRotation) {
            eligible.removeIf(i -> weights[snapshot[i].index] < tierThreshold);
        }
        if (eligible.isEmpty()) {
            return new Integer[0];
        }

        double totalWeight = 0;
        for (int slotPosition : eligible) {
            long weight = weights[snapshot[slotPosition].index];
            schedulingCredits[snapshot[slotPosition].index] += weight;
            totalWeight += weight;
        }

        long rotationSeed = CURSOR.getAndIncrement();
        eligible.sort((left, right) -> {
            double leftCredit = schedulingCredits[snapshot[left].index];
            double rightCredit = schedulingCredits[snapshot[right].index];
            int byCredit = Double.compare(rightCredit, leftCredit);
            if (byCredit != 0) {
                return byCredit;
            }
            return Long.compare(
                    Math.floorMod(left - rotationSeed, snapshot.length),
                    Math.floorMod(right - rotationSeed, snapshot.length));
        });

        int selected = eligible.remove(0);
        schedulingCredits[snapshot[selected].index] -= totalWeight;
        eligible.add(0, selected);
        return eligible.toArray(new Integer[0]);
    }

    /**
     * A slot can be attempted when usable (or probing) AND not
     * currently owned by another worker thread.
     * On acquire, marks the slot busy.
     */
    private static boolean tryAcquire(Slot s, long nowNanos) {
        if (!isEligibleForDispatch(s, nowNanos)) {
            return false;   // cooling down
        }
        return s.busy.compareAndSet(false, true);
    }

    private static boolean isEligibleForDispatch(Slot slot, long nowNanos) {
        return slot.usable || nowNanos >= slot.retryAtNanos;
    }

    /**
     * Single-device dispatch with health reporting. Never throws.
     * Caller owns s.busy around this call.
     */
    private static boolean dispatchTo(
            Slot s,
            int x, int z,
            int[] heightmap,
            double[] output,
            DeviceProcessor processor
    ) {
        int deviceIndex = s.index;
        long started = System.nanoTime();
        com.astryon.lte.monitor.LTEStats.gpuWorkStarted();
        double[] result = null;
        Throwable failure = null;

        try {
            result = processor.process(x, z, deviceIndex, heightmap);
        } catch (Throwable t) {
            failure = t;
        }

        if (result != null && result.length == 256) {
            System.arraycopy(result, 0, output, 0, 256);
            report(deviceIndex, true);
            DeviceTelemetry.recordDispatch(slotIndexOf(s), true,
                    System.nanoTime() - started);
            LAST_ACTIVITY_NS.set(System.nanoTime());
            maybeLogStatus();
            return true;
        }

        report(deviceIndex, false);

        DeviceTelemetry.recordDispatch(slotIndexOf(s), false,
                System.nanoTime() - started);
        String reason = failure != null
                ? failure.getClass().getSimpleName() + ": "
                        + String.valueOf(failure.getMessage())
                : result == null ? "native returned no result"
                        : "native returned " + result.length + " values";
        System.out.println("[LTE] GPU dispatch failed on device "
                + deviceIndex + " (" + reason + ") - cooling down "
                + (COOLDOWN_MS / 1000) + "s");

        return false;
    }

    private static int slotIndexOf(Slot s) {
        Slot[] snapshot = slots;
        for (int i = 0; i < snapshot.length; i++) {
            if (snapshot[i] == s) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Emits a multi-line scheduler/telemetry status at most once per
     * STATUS_INTERVAL_MS, and only while work is actually flowing.
     * Called from the dispatch hot path; the common case is two
     * volatile reads.
     */
    private static void maybeLogStatus() {
        long nowMs = System.nanoTime() / 1_000_000L;

        if (nowMs - lastStatusMs < STATUS_INTERVAL_MS) {
            return;
        }

        lastStatusMs = nowMs;

        if (!com.astryon.lte.config.LTEConfig.verbose) {
            return;   // quiet mode: only activity-gated lines exist
        }

        List<String> names = new ArrayList<>();
        List<Long> scores = new ArrayList<>();
        List<Boolean> usable = new ArrayList<>();

        for (Slot s : slots) {
            names.add(s.name);
            scores.add(weights[s.index]);
            usable.add(s.usable);
        }

        System.out.println(DeviceTelemetry.snapshot(
                names, scores, usable));
    }

    /**
     * Diagnostics string for /lte status style output.
     */
    public static String describeDevices() {
        Slot[] snapshot = slots;
        if (snapshot.length == 0) {
            return "no devices";
        }

        StringBuilder b = new StringBuilder();
        for (Slot s : snapshot) {
            if (b.length() > 0)
                b.append(", ");
            b.append(s.name);
            if (!s.usable) {
                b.append(" [unhealthy]");
            }
        }
        return b.toString();
    }

    /** True when the device can accept work right now. */
    public static boolean isDeviceUsable(int slot) {
        Slot[] snapshot = slots;
        if (slot < 0 || slot >= snapshot.length) {
            return false;
        }
        return isEligibleForDispatch(snapshot[slot], System.nanoTime());
    }

    /** Measured benchmark score for the slot, 0 when unknown. */
    public static long deviceScore(int slot) {
        Slot[] snapshot = slots;
        if (slot < 0 || slot >= snapshot.length) {
            return 0;
        }
        return weights[snapshot[slot].index];
    }

    /** Human-readable name of the slot's device. */
    public static String deviceName(int slot) {
        Slot[] snapshot = slots;
        if (slot < 0 || slot >= snapshot.length) {
            return "?";
        }
        return snapshot[slot].name;
    }

    static void configureForTests(
            List<DeviceCandidate> candidates,
            int nativeDeviceCount,
            String configuredPin,
            boolean allowSlowDevices) {
        configureDevices(candidates, nativeDeviceCount,
                configuredPin, allowSlowDevices);
        initialized = true;
        initializedAtNanos = System.nanoTime();
    }

    static void resetForTests() {
        slots = new Slot[0];
        weights = new long[0];
        schedulingCredits = new double[0];
        pinnedDevice = -1;
        weightedRotation = true;
        initialized = false;
        CURSOR.set(0);
        DeviceTelemetry.reset();
    }
}
