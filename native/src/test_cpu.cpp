#include "CpuCompute.h"

#include <cstdint>
#include <cstdio>
#include <limits>

namespace
{

int g_failures = 0;

void Expect(bool condition, const char* message)
{
    std::printf("%s: %s\n", condition ? "PASS" : "FAIL", message);
    if (!condition)
    {
        ++g_failures;
    }
}

double ExpectedGradient(const int* heights, int index)
{
    const int x = index % 16;
    const int z = index / 16;
    const auto current = static_cast<std::int64_t>(heights[index]);
    std::int64_t gradient = 0;

    if (x < 15)
    {
        const auto east = static_cast<std::int64_t>(heights[index + 1]);
        gradient += east > current ? east - current : current - east;
    }
    if (z < 15)
    {
        const auto south = static_cast<std::int64_t>(heights[index + 16]);
        gradient += south > current ? south - current : current - south;
    }

    return static_cast<double>(gradient);
}

} // namespace

int main()
{
    int heights[256];
    double output[256] = {};
    for (int i = 0; i < 256; ++i)
    {
        heights[i] = (i * 13) % 97 - 32;
    }

    const bool processed = LTE::CpuCompute::ProcessTerrain(0, 0, heights, output);
    Expect(processed, "CPU implementation processes a valid 16x16 input");

    bool exact = processed;
    for (int i = 0; i < 256 && exact; ++i)
    {
        exact = output[i] == ExpectedGradient(heights, i);
    }
    Expect(exact, "all 256 outputs match the exact integer gradient reference");

    double repeated[256] = {};
    const bool repeatedProcessed =
        LTE::CpuCompute::ProcessTerrain(0, 0, heights, repeated);
    bool deterministic = processed && repeatedProcessed;
    for (int i = 0; i < 256 && deterministic; ++i)
    {
        deterministic = output[i] == repeated[i];
    }
    Expect(deterministic, "identical input produces deterministic output");

    Expect(!LTE::CpuCompute::ProcessTerrain(0, 0, nullptr, output),
           "null input is rejected safely");
    Expect(!LTE::CpuCompute::ProcessTerrain(0, 0, heights, nullptr),
           "null output is rejected safely");

    int extremes[256] = {};
    extremes[0] = std::numeric_limits<int>::min();
    extremes[1] = std::numeric_limits<int>::max();
    extremes[16] = std::numeric_limits<int>::max();
    double extremeOutput[256] = {};
    const bool extremeProcessed =
        LTE::CpuCompute::ProcessTerrain(0, 0, extremes, extremeOutput);
    Expect(extremeProcessed && extremeOutput[0] == 8589934590.0,
           "full int range differences are handled without overflow");

    return g_failures == 0 ? 0 : 1;
}
