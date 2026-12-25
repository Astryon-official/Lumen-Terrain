package com.astryon.lte.gpu;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DeviceSchedulerIndexTest {
    @AfterEach
    void resetScheduler() {
        DeviceScheduler.resetForTests();
    }

    @Test
    void pinUsesNativeIndexAfterEarlierDevicesWereExcluded() {
        DeviceScheduler.configureForTests(
                List.of(
                        new DeviceScheduler.DeviceCandidate(1, "Intel GPU", 100),
                        new DeviceScheduler.DeviceCandidate(3, "NVIDIA GPU", 200)),
                4, "1", true);
        List<Integer> dispatched = new ArrayList<>();

        assertTrue(dispatch(dispatched));
        assertEquals(List.of(1), dispatched);
        assertEquals("Intel GPU", DeviceScheduler.deviceName(0));
        assertEquals("NVIDIA GPU", DeviceScheduler.deviceName(1));
    }

    @Test
    void failedBenchmarksAreExcludedAndAutoRotationRetainsNativeIndices() {
        DeviceScheduler.configureForTests(
                List.of(
                        new DeviceScheduler.DeviceCandidate(1, "GPU one", 100),
                        new DeviceScheduler.DeviceCandidate(2, "failed benchmark", 0),
                        new DeviceScheduler.DeviceCandidate(4, "GPU four", 100)),
                5, "auto", true);
        List<Integer> dispatched = new ArrayList<>();

        for (int i = 0; i < 8; i++) {
            assertTrue(dispatch(dispatched));
        }

        assertEquals(2, dispatched.stream().distinct().count());
        assertTrue(dispatched.contains(1));
        assertTrue(dispatched.contains(4));
        assertFalse(dispatched.contains(2));
    }

    @Test
    void unavailablePinnedNativeIndexFallsBackWithoutPinningAnotherSlot() {
        DeviceScheduler.configureForTests(
                List.of(new DeviceScheduler.DeviceCandidate(2, "GPU two", 100)),
                3, "0", true);
        List<Integer> dispatched = new ArrayList<>();

        assertTrue(dispatch(dispatched));
        assertEquals(List.of(2), dispatched);
    }

    @Test
    void heterogeneousDeviceFailoverUsesNativeDeviceIndices() {
        DeviceScheduler.configureForTests(
                List.of(
                        new DeviceScheduler.DeviceCandidate(1, "fast GPU", 200),
                        new DeviceScheduler.DeviceCandidate(3, "slow GPU", 50)),
                4, "auto", true);
        List<Integer> dispatched = new ArrayList<>();

        boolean success = DeviceScheduler.processWithFailover(
                0, 0, new int[256], new double[256],
                (x, z, deviceIndex, heights) -> {
                    dispatched.add(deviceIndex);
                    return deviceIndex == 1 ? null : new double[256];
                });

        assertTrue(success);
        assertEquals(List.of(1, 3), dispatched);
    }

    @Test
    void dispatchPreservesCoordinatesAndNativeDeviceIndexOrder() {
        DeviceScheduler.configureForTests(
                List.of(new DeviceScheduler.DeviceCandidate(
                        2, "GPU two", 100)),
                3, "auto", true);
        int chunkX = 1000;
        int chunkZ = 1001;

        assertTrue(DeviceScheduler.processWithFailover(
                chunkX, chunkZ, new int[256], new double[256],
                (x, z, deviceIndex, heights) -> {
                    assertEquals(chunkX, x);
                    assertEquals(chunkZ, z);
                    assertEquals(2, deviceIndex);
                    return new double[256];
                }));
    }

    @Test
    void cooledDownDeviceBecomesEligibleForSchedulingAgain() {
        DeviceScheduler.configureForTests(
                List.of(new DeviceScheduler.DeviceCandidate(0, "GPU", 100)),
                1, "auto", true);
        DeviceScheduler.report(0, false);

        long beforeRetry = System.nanoTime();
        long afterCooldown = beforeRetry + TimeUnit.SECONDS.toNanos(6);

        assertEquals(0, DeviceScheduler.usableDeviceCount(beforeRetry));
        assertEquals(0, DeviceScheduler.aggregateScore(beforeRetry));
        assertEquals(1, DeviceScheduler.usableDeviceCount(afterCooldown));
        assertEquals(100, DeviceScheduler.aggregateScore(afterCooldown));
    }

    @Test
    void allowSlowDevicesDistributesNormalWorkByMeasuredCapacity() {
        DeviceScheduler.configureForTests(
                List.of(
                        new DeviceScheduler.DeviceCandidate(1, "fast GPU", 200),
                        new DeviceScheduler.DeviceCandidate(3, "slow GPU", 50)),
                4, "auto", true);
        List<Integer> dispatched = new ArrayList<>();

        for (int i = 0; i < 100; i++) {
            assertTrue(dispatch(dispatched));
        }

        assertEquals(80, dispatched.stream().filter(index -> index == 1).count());
        assertEquals(20, dispatched.stream().filter(index -> index == 3).count());
    }

    @Test
    void disablingSlowDevicesKeepsThemOutOfNormalDispatch() {
        DeviceScheduler.configureForTests(
                List.of(
                        new DeviceScheduler.DeviceCandidate(1, "fast GPU", 200),
                        new DeviceScheduler.DeviceCandidate(3, "slow GPU", 50)),
                4, "auto", false);
        List<Integer> dispatched = new ArrayList<>();

        for (int i = 0; i < 20; i++) {
            assertTrue(dispatch(dispatched));
        }

        assertEquals(List.of(1), dispatched.stream().distinct().toList());
    }

    private static boolean dispatch(List<Integer> dispatched) {
        return DeviceScheduler.processWithFailover(
                0, 0, new int[256], new double[256],
                (x, z, deviceIndex, heights) -> {
                    dispatched.add(deviceIndex);
                    double[] result = new double[256];
                    Arrays.fill(result, 1.0);
                    return result;
                });
    }
}
