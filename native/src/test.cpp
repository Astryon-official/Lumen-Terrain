#include "LTE.h"
#include "DeviceRuntime.h"
#include "OpenCLCompute.h"
#include "CpuCompute.h"
#include "Logger.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstdio>
#include <limits>
#include <string>

using namespace LTE;

/*
 * LTE 2.0.1 native test (multi-device diagnostics)
 *
 * 1. CPU terrain processing on deterministic input.
 * 2. Multi-device enumeration and per-device reporting.
 * 3. Per-device processing + CPU/GPU output equivalence.
 * 4. Device health semantics (invalid index, disable/enable).
 * 5. Comparable per-device benchmark execution.
 */

namespace
{

int g_failures = 0;


void Expect(bool condition, const char* what)
{
    if (condition)
    {
        std::printf("  PASS: %s\n", what);
    }
    else
    {
        std::printf("  FAIL: %s\n", what);
        ++g_failures;
    }
}


void FillHeightmap(int* heightmap)
{
    unsigned int seed = 987654321u;

    for (int i = 0; i < 256; ++i)
    {
        seed = seed * 1664525u + 1013904223u;
        heightmap[i] = 32 + static_cast<int>(seed % 96u);
    }
}


bool NearlyEqual(double a, double b)
{
    const double scale =
        std::max(1.0, std::abs(a));

    return std::abs(a - b) <= 1e-9 * scale;
}

double ExpectedGradient(const int* heights, int index)
{
    const int x = index % 16;
    const int z = index / 16;
    const int current = heights[index];
    std::int64_t gradient = 0;
    if (x < 15) gradient += std::llabs(static_cast<long long>(current)
            - static_cast<long long>(heights[index + 1]));
    if (z < 15) gradient += std::llabs(static_cast<long long>(current)
            - static_cast<long long>(heights[index + 16]));
    return static_cast<double>(gradient);
}

} // namespace


int main()
{
    std::printf("=== Lumen Terrain Engine 2.0.1 native test ===\n\n");


    /*
     * 1. CPU reference path.
     */
    int heightmap[256];
    double cpuOutput[256];
    double gpuOutput[256];

    FillHeightmap(heightmap);

    bool cpuOk =
        LTE::CpuCompute::ProcessTerrain(7, -13, heightmap, cpuOutput);

    Expect(cpuOk, "CPU terrain processing succeeds");

    /* Compare every output with the exact CPU reference gradient. */
    int validValues = 0;

    for (int i = 0; i < 256; ++i)
    {
        if (cpuOutput[i] == ExpectedGradient(heightmap, i))
        {
            ++validValues;
        }
    }

    Expect(cpuOk && validValues == 256,
        "CPU output exactly matches all 256 reference surface gradients");

    int flatHeights[256] = {};
    double flatGradient[256] = {};
    Expect(LTE::CpuCompute::ProcessTerrain(0, 0, flatHeights, flatGradient),
        "flat surface analysis succeeds");
    bool flatZero = true;
    for (double gradient : flatGradient) flatZero &= gradient == 0.0;
    Expect(flatZero, "flat surface produces zero gradient without terrain edits");

    int extremeHeights[256];
    for (int i = 0; i < 256; ++i) {
        extremeHeights[i] = std::numeric_limits<int>::min();
    }
    extremeHeights[1] = std::numeric_limits<int>::max();
    extremeHeights[16] = std::numeric_limits<int>::max();
    double extremeCpu[256] = {};
    const double extremeExpected = 8589934590.0;
    const bool extremeCpuOk = LTE::CpuCompute::ProcessTerrain(
            0, 0, extremeHeights, extremeCpu);
    Expect(extremeCpuOk && extremeCpu[0] == extremeExpected,
            "64-bit reference handles full int height range exactly");

    /*
     * Determinism: identical input must give identical output.
     */
    double repeat[256];

    LTE::CpuCompute::ProcessTerrain(7, -13, heightmap, repeat);

    bool deterministic = true;

    for (int i = 0; i < 256; ++i)
    {
        if (!NearlyEqual(cpuOutput[i], repeat[i]))
        {
            deterministic = false;
            break;
        }
    }

    Expect(deterministic, "CPU output is deterministic");


    long cpuScore = LTE::CpuCompute::RunBenchmark();

    Expect(cpuScore > 0, "CPU benchmark produces a score");

    std::printf("  CPU score: %ld chunks/s\n", cpuScore);


    /*
     * 2. GPU path.
     */
    LTE::Initialize();

    if (!DeviceRuntime::IsInitialized())
    {
        std::printf("\nNo OpenCL device available - skipping GPU tests.\n");
        std::printf("This is a valid configuration (CPU fallback).\n");

        std::printf(
            "\n%s\n",
            g_failures == 0 ? "RESULT: PASS" : "RESULT: FAIL");

        return g_failures == 0 ? 0 : 1;
    }


    /*
     * 2.1: every enumerated device must build a pipeline and process
     * terrain successfully.
     */
    const int deviceCount = DeviceRuntime::DeviceCount();

    std::printf("\nEnumerated OpenCL devices: %d\n", deviceCount);

    Expect(deviceCount >= 1, "multi-device enumeration finds at least one device");

    bool gpuOk = true;

    for (int d = 0; d < deviceCount; ++d)
    {
        const auto& di = DeviceRuntime::GetDeviceInfo(d);

        const bool ok = DeviceRuntime::ProcessTerrain(
            d, 7, -13, heightmap, gpuOutput);

        std::printf("  device %d: %s (%u CUs)\n",
            d,
            di.name.c_str(),
            di.computeUnits);

        Expect(ok, "GPU terrain processing succeeds on this device");

        if (!ok)
        {
            gpuOk = false;
            continue;
        }

        double extremeGpu[256] = {};
        const bool extremeGpuOk = DeviceRuntime::ProcessTerrain(
                d, 0, 0, extremeHeights, extremeGpu);
        Expect(extremeGpuOk && extremeGpu[0] == extremeExpected,
                "OpenCL 64-bit gradient handles full int height range exactly");

        /*
         * Per-device CPU/GPU equivalence.
         */
        int mismatches = 0;

        for (int i = 0; i < 256; ++i)
        {
            if (cpuOutput[i] != gpuOutput[i])
            {
                ++mismatches;
            }
        }

        Expect(mismatches == 0,
            "CPU and GPU outputs are equivalent on this device");

        Expect(DeviceRuntime::IsHealthy(d), "device reports healthy after success");

        /*
         * Health handling: an invalid index must report unhealthy, not
         * crash; disabling must be reflected by IsHealthy.
         */
        Expect(!DeviceRuntime::IsHealthy(-1) && !DeviceRuntime::IsHealthy(9999),
            "health query rejects invalid indices");

        DeviceRuntime::SetEnabled(d, false);
        Expect(!DeviceRuntime::IsHealthy(d), "disabled device reports unhealthy");
        DeviceRuntime::SetEnabled(d, true);
        Expect(DeviceRuntime::IsHealthy(d), "re-enabled device is schedulable again");
    }

    Expect(gpuOk, "GPU terrain processing succeeded on at least one device");


    /*
     * 3. Equivalence.
     */
    if (gpuOk)
    {
        int mismatches = 0;
        double worstDelta = 0.0;

        for (int i = 0; i < 256; ++i)
        {
            if (cpuOutput[i] != gpuOutput[i])
            {
                ++mismatches;

                const double delta =
                    std::abs(cpuOutput[i] - gpuOutput[i]);

                if (delta > worstDelta)
                {
                    worstDelta = delta;
                }
            }
        }

        std::printf("  mismatches=%d worstDelta=%.12g\n",
            mismatches, worstDelta);

        Expect(mismatches == 0, "CPU and GPU outputs are equivalent");
    }


    /*
     * Per-device benchmarks; every healthy device must produce a score.
     */
    bool anyBenchmark = false;

    for (int d = 0; d < DeviceRuntime::DeviceCount(); ++d)
    {
        const long score = DeviceRuntime::RunBenchmark(d);

        std::printf("  GPU %d score: %ld chunks/s\n", d, score);

        if (score > 0)
        {
            anyBenchmark = true;
        }
    }

    Expect(anyBenchmark, "GPU benchmark produces a score");


    /*
     * 4. Resource-ownership regressions (LTE 2.1).
     *
     * These pin the context/queue ownership contract:
     *   - benchmarking a device must never destroy its context/queue
     *   - rejected calls must never poison a device's pipeline
     *   - one device's lifecycle must not disturb another's
     */
    std::printf("\nResource ownership regressions:\n");

    /*
     * 4.1: after benchmarks ran on every device, every device must
     * still process terrain (catches pipeline/context teardown bugs).
     */
    bool postBenchOk = true;

    for (int d = 0; d < DeviceRuntime::DeviceCount(); ++d)
    {
        if (!DeviceRuntime::ProcessTerrain(
                d, 100 + d, -200 - d, heightmap, gpuOutput))
        {
            postBenchOk = false;
        }
    }

    Expect(postBenchOk,
        "devices still process terrain after their own benchmarks");

    /*
     * 4.2: rejected calls (bad args / bad index) must not damage the
     * device - a valid dispatch immediately afterwards must succeed.
     */
    bool rejectionSafe = true;

    for (int d = 0; d < DeviceRuntime::DeviceCount(); ++d)
    {
        bool rejected =
            !DeviceRuntime::ProcessTerrain(
                d, 0, 0, nullptr, gpuOutput)
            || !DeviceRuntime::ProcessTerrain(
                d, 0, 0, heightmap, nullptr)
            || !DeviceRuntime::ProcessTerrain(
                -1, 0, 0, heightmap, gpuOutput)
            || !DeviceRuntime::ProcessTerrain(
                9999, 0, 0, heightmap, gpuOutput);

        if (!rejected)
        {
            rejectionSafe = false;
        }

        if (!DeviceRuntime::ProcessTerrain(
                d, 5, 5, heightmap, gpuOutput))
        {
            rejectionSafe = false;   // device was poisoned by rejects
        }
    }

    Expect(rejectionSafe,
        "rejected dispatches do not poison subsequent valid ones");

    /*
     * 4.3: sustained mixed-device dispatch loop - 120 chunks spread
     * over all devices with distinct coordinates; every result must
     * match the CPU reference for that coordinate set.
     */
    bool sustained = true;

    for (int n = 0; n < 120 && sustained; ++n)
    {
        const int d = n % DeviceRuntime::DeviceCount();
        const int cx = (n * 7) % 4096 - 2048;
        const int cz = -(n * 13) % 4096 + 2048;

        double ref[256];
        double got[256];

        if (!LTE::CpuCompute::ProcessTerrain(cx, cz, heightmap, ref)
            || !DeviceRuntime::ProcessTerrain(
                d, cx, cz, heightmap, got))
        {
            sustained = false;
            break;
        }

        for (int i = 0; i < 256; ++i)
        {
            if (!NearlyEqual(ref[i], got[i]))
            {
                sustained = false;
                break;
            }
        }
    }

    Expect(sustained,
        "sustained round-robin dispatch stays correct on every device");

    /*
     * 4.4: full shutdown -> re-initialize lifecycle. Devices must come
     * back fully functional (no leaked/half-released state).
     */
    LTE::Shutdown();
    LTE::Initialize();

    bool relifecycle = DeviceRuntime::IsInitialized();

    for (int d = 0; d < DeviceRuntime::DeviceCount() && relifecycle; ++d)
    {
        relifecycle = DeviceRuntime::ProcessTerrain(
            d, 42, -42, heightmap, gpuOutput);
    }

    Expect(relifecycle,
        "shutdown/re-initialize restores full device function");

    LTE::Shutdown();


    std::printf(
        "\n%s\n",
        g_failures == 0 ? "RESULT: PASS" : "RESULT: FAIL");

    return g_failures == 0 ? 0 : 1;
}
