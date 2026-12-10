#pragma once

#include <cmath>
#include <cstdint>
#include <cstdlib>

/*
 * Read-only surface metric shared by native CPU and OpenCL implementations.
 * It derives the L1 height gradient against +X and +Z neighbors from a
 * completed chunk snapshot. This output is diagnostic data only: it is never
 * written to Minecraft terrain and does not replace any vanilla calculation.
 *
 * OpenCL signed 64-bit output avoids floating-point rounding and overflow for
 * every possible pair of int height samples. JNI's double transfer is exact
 * for the maximum two-neighbor gradient (less than 2^34).
 */
namespace LTE {

class TerrainAlgorithm {
public:
    static constexpr int CHUNK_SIZE = 16;
    static constexpr int COLUMN_COUNT = CHUNK_SIZE * CHUNK_SIZE;

    static void RunColumn(const int* heightmap, int index, double* output) {
        const int x = index % CHUNK_SIZE;
        const int z = index / CHUNK_SIZE;
        const int current = heightmap[index];

        std::int64_t gradient = 0;
        if (x < CHUNK_SIZE - 1) {
            gradient += std::llabs(static_cast<long long>(current)
                    - static_cast<long long>(heightmap[index + 1]));
        }
        if (z < CHUNK_SIZE - 1) {
            gradient += std::llabs(static_cast<long long>(current)
                    - static_cast<long long>(heightmap[index + CHUNK_SIZE]));
        }
        output[index] = static_cast<double>(gradient);
    }

    static void RunChunk(const int* heightmap, int chunkX, int chunkZ,
                         double* output) {
        (void)chunkX;
        (void)chunkZ;
        for (int i = 0; i < COLUMN_COUNT; ++i) {
            RunColumn(heightmap, i, output);
        }
    }

    static constexpr const char* KERNEL_SOURCE = R"CLC(
__kernel void generateTerrain(
    __global const int* heightmap,
    __global long* output,
    const int chunkX,
    const int chunkZ)
{
    const int index = get_global_id(0);
    if (index >= 256) return;

    const int x = index % 16;
    const int z = index / 16;
    const int current = heightmap[index];
    long gradient = 0;
    if (x < 15) {
        long difference = (long)current - (long)heightmap[index + 1];
        gradient += difference < 0 ? -difference : difference;
    }
    if (z < 15) {
        long difference = (long)current - (long)heightmap[index + 16];
        gradient += difference < 0 ? -difference : difference;
    }
    output[index] = gradient;
}
)CLC";
};

} // namespace LTE
