package com.astryon.lte.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HybridSchedulerTest {
    @AfterEach
    void reset() {
        HybridScheduler.resetForTests();
    }

    @Test
    void independentTasksAreSplitByMeasuredCapacity() {
        int cpu = 0;
        int gpu = 0;
        for (int i = 0; i < 100; i++) {
            Backend assigned = HybridScheduler.routeForCapacity(
                    900, 100, 0, 0, 2, 1, false, true);
            if (assigned == Backend.GPU) gpu++;
            else cpu++;
        }
        assertTrue(gpu >= 9 && gpu <= 11, "GPU share should track its measured 10% capacity");
        assertEquals(100 - gpu, cpu);
    }

    @Test
    void queuePressureMovesWorkToTheLessLoadedResource() {
        int gpu = 0;
        for (int i = 0; i < 10; i++) {
            if (HybridScheduler.routeForCapacity(
                    100, 100, 8, 0, 1, 1, false, true) == Backend.GPU) gpu++;
        }
        assertTrue(gpu > 5, "CPU queue backlog should shift tasks toward the GPU queue");
    }

    @Test
    void unavailableGpuAlwaysUsesCpuAndDoesNotReportGpuWork() {
        for (int i = 0; i < 100; i++) {
            assertEquals(Backend.CPU, HybridScheduler.routeForCapacity(
                    100, 100, 0, 0, 2, 1, true, false));
        }
    }
}
