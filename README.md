# Lumen Terrain

**Server-side terrain diagnostics for Minecraft 26.4 (Fabric).**

LTE observes generated chunks and computes read-only surface diagnostics. Source inspection finds no LTE path that writes chunk blocks, heightmaps, biomes, structures, or features. This describes the inspected code, not an experimental proof that all LTE and vanilla world files are identical. CPU workers and optional OpenCL GPU workers can process separate diagnostic tasks concurrently; this does not accelerate Minecraft's terrain generation.

## Compatibility

| Component | Target |
|---|---|
| Minecraft | 26.4 |
| Fabric Loader | 0.20.1 (tested) |
| Fabric API | 0.169.3+26.4 |
| Java | 25 (required; later runtime versions have not been verified) |
| Gradle wrapper | 9.8.0 |

The build pins published Fabric Loom 1.19.7 and uses the Gradle 9.8 wrapper. Fabric metadata allows Loader 0.20.1 and later and Java 25 and later; later versions have not been tested here.

The formal development version is **2.0.0** (short form **2.0**) for Minecraft 26.4. Earlier 2.0.1-labeled artifacts were premature metadata for this same intended version, not a separate release. This correction does not change the roadmap's planned VRAM, DRAM, macOS x86-64, machine-learning, or predictive-generation milestones.

## Read-only analysis pipeline

LTE listens to Fabric API's `ServerChunkEvents.CHUNK_LOAD` event and observes only callbacks whose `generated` flag is true. This is the supported replacement for the deprecated `CHUNK_GENERATE` event. It copies a dimension-aware 256-column surface snapshot and queues only that detached integer array. Minecraft's `ChunkAccess.getHeight` lazily creates and stores a heightmap when one is absent, so LTE does not call it. LTE reads an already-present heightmap through the read-only heightmap collection, or scans chunk block states with the exact `WORLD_SURFACE_WG` predicate if the map is absent.

The snapshot copy allocates and copies 256 heights for each observed chunk. When a suitable heightmap is already available, LTE reads 256 column values; when it is unavailable, the callback may scan block states down the chunk's full build-height range for each column until it finds a matching surface. That fallback can cost more. Snapshot extraction happens in the generated-chunk callback, so this work can add CPU time to the generation thread. Normally only the detached diagnostic computation is queued for workers; if the bounded queue is full, LTE computes that small CPU diagnostic inline in the callback. These are potential timing and CPU costs, not evidence that LTE changes world-generation output.

Workers derive the L1 height gradient between each column and its in-chunk +X and +Z neighbors. The OpenCL kernel uses signed 64-bit integer math; the Java/native CPU implementations use the same contract, including full-range integer heights. The result is used only for aggregate diagnostics; LTE has no chunk mutation or terrain-commit path.

The event handler does not wait for worker computation. Source inspection shows that neither the queued path nor the queue-full inline path writes block states, heightmaps, random state, biome data, structures, or feature data. There are no in-generation noise, density, material-rule, or feature calculations in LTE that can be safely substituted for Minecraft's implementations, so those remain outside LTE's diagnostic pipeline.

The CPU/GPU work accelerates only derived surface diagnostics; it does not accelerate vanilla terrain generation. True generation acceleration needs a separately validated replacement for a specific vanilla calculation and exact parity tests before it can be enabled.

## Compute backends

LTE runs dedicated CPU workers and one GPU worker for each schedulable OpenCL device. The bounded queue assigns each independent task to exactly one worker pool using measured CPU/GPU throughput, current worker/device load, queued work, and GPU availability. `backend=auto` uses a capacity-weighted hybrid policy; `backend=gpu` gives GPU tasks preference while CPU workers continue processing separate tasks; `backend=cpu` disables GPU task routing. GPU work that fails is retried on CPU. Multiple GPUs share work through the device scheduler.

Status output reports actual CPU/GPU task counts, GPU fallbacks, queue-full CPU fallbacks, CPU worker utilization and throughput, queue latency, and per-device active state, utilization, dispatches, failures, and measured throughput. Device discovery by itself is not counted as GPU work.

The C++ CPU implementation and OpenCL kernel share `native/include/TerrainAlgorithm.h`. The Java CPU path returns the same per-column integer gradients. GPU support is optional and requires a compatible OpenCL runtime and driver. Reported native loading, discovery, JNI, or dispatch failures leave the Java CPU backend available; a process-level native or driver fault cannot be contained in-process.

## Native platforms

These are the four targets configured in the native build and JAR assembly workflow. The CI results below belong to the earlier 2.0.1-labeled candidate and do not verify the corrected 2.0.0 source. The corrected build has passed local Linux x86-64 native/JNI tests and live GPU dispatch; the current four-target CI run and strict cross-platform JAR check remain pending.

| Platform | Native artifact | Earlier candidate verification |
|---|---|---|
| Windows x86-64 | DLL | Earlier candidate CI build, CPU CTest, and Java tests passed; current source not CI-tested; physical GPU not tested |
| Linux x86-64 | .so | Earlier candidate CI passed; corrected 2.0.0 passed local CMake/OpenCL/JNI tests and 12 live GPU dispatches on Intel UHD 630 |
| Linux ARM64 | .so | Earlier candidate CI build, CTest, and Java tests passed; current source and physical hardware not tested |
| macOS ARM64 | .dylib | Earlier candidate CI build, CTest, and Java tests passed; current source and physical hardware not tested |

Windows ARM64 and macOS x86-64 are not supported by the current native bundle. A server without a bundled native library or OpenCL device uses the Java CPU path.

## Installation

Install the mod JAR and Fabric API in the server's mods directory, then start the dedicated server with Java 25 or later. LTE is a server mod and does not require a client mod.

## Configuration

LTE creates config/lte.properties with these settings:

```properties
backend=auto
gpuDevice=auto
allowSlowDevices=true
workerThreads=auto
maxQueueSize=512
verbose=false
```

- backend: auto (hybrid), gpu (GPU-preferred hybrid), or cpu (CPU-only).
- gpuDevice: auto or a device index.
- allowSlowDevices: allow slower usable GPUs to participate.
- workerThreads: CPU worker count. `auto` uses min(4, max(1, CPU cores / 4)); explicit values can be 1 to 8. LTE adds one GPU worker per schedulable device.
- maxQueueSize: maximum queued and active read-only analyses. If full, the new chunk's small diagnostic analysis runs inline on CPU.
- verbose: print per-chunk diagnostics.

## Build and verification

Build and run the Java test suite:

```bash
./gradlew clean test build
```

Build and run the native test executable:

```bash
cmake -S native -B native/build -DCMAKE_BUILD_TYPE=Release
cmake --build native/build --config Release --parallel
native/build/LTE_Test
```

The portable CPU-only native test is registered with CTest and does not require an OpenCL runtime:

```bash
ctest --test-dir native/build --build-config Release --output-on-failure
```

Run `LTE_Test` separately when an OpenCL runtime is installed. It checks CPU/OpenCL equivalence on every enumerated device, and completes with the CPU checks when no device is available. Windows runtime OpenCL comes from installed GPU drivers; the native DLL is linked to the standard `OpenCL.dll` loader.

The JAR includes native artifacts staged under native/artifacts/<platform>/. The workflow builds Windows x86-64, Linux x86-64, Linux ARM64, and macOS ARM64; each matrix job runs CTest and the Java tests. It uploads each platform binary and its test report for inspection, then a dependent job assembles the runtime JAR and checks that it contains exactly the four expected native paths with no unsupported or extra native files. A failed matrix build/test or package check prevents the final JAR artifact from being uploaded. A local JAR without staged native artifacts remains CPU-capable. Gradle staging clears its prior generated output before collecting artifacts, preventing stale platform binaries from leaking into a later local build.

After a successful Actions run, download `lumen-terrain-engine-cross-platform` from the run's **Artifacts** section. Each native build and test report is available separately as `native-<platform-id>` and `test-reports-<platform-id>`. Verify a downloaded JAR with:

```bash
python3 tools/verify_native_jar.py lumen-terrain-engine-2.0.0.jar
```

Native development requires CMake 3.20 or later, a C++20 compiler, Java 25 JNI headers, and the vendored Khronos OpenCL headers. Linux builds need the OpenCL ICD loader development package (`ocl-icd-opencl-dev` on Ubuntu); macOS links the system OpenCL framework. Windows x86-64 requires the Visual Studio x64 C++ toolchain (`cl.exe` and `lib.exe`): CMake creates a 64-bit OpenCL import library from the vendored `native/third_party/opencl.def`, so an OpenCL SDK is not required to compile. Running the Windows GPU test still requires the standard `OpenCL.dll` loader and compatible Intel/NVIDIA vendor drivers. Hosted CI has no GPU, so it runs the CPU native test on Windows and cannot validate Windows device enumeration or dispatch. Linux and macOS workflow jobs also run the full native harness when their OpenCL loader/framework is available; a physical GPU is not expected there.

## Current verification and limits

Verification and limitations are recorded in `ENGINEERING-AUDIT.md`. The Java suite covers queue lifecycle, hybrid routing policy, deterministic diagnostics, and CPU fallback. Native CPU/OpenCL comparisons use exact integer gradients.

Historical 26.3 server testing exercised the generated-chunk observer, CPU/GPU work distribution, and a birch forest area. Separate vanilla-only and LTE worlds used the same seed and settings. Their full saved chunk NBT did not match; repeated vanilla-only runs also differed, so exact vanilla parity is not established by the multi-run test. This is not a Minecraft 26.4 world-generation test. `tools/compare_generated_worlds.py` compares chunk NBT while ignoring only the per-chunk `LastUpdate` game-time field.

Minecraft 26.4 adds Ice Caves and changes world-upgrade generation, data-pack/resource-pack formats, terrain vertex data, and the default graphics backend. LTE's observer consumes generated chunk height data and does not implement terrain generation or client rendering; no rendering/Vulkan code or terrain vertex data is used by this server-only mod. The corrected 2.0.0 build was tested on an isolated Minecraft 26.4 server: 162 generated chunks were observed, with 12 successful Intel UHD 630 GPU dispatches, 150 CPU analyses, and no GPU fallbacks. The four-target CI matrix for this corrected source, client gameplay, and exact vanilla parity remain unverified. Earlier 2.0.1-labeled CI results are historical candidate evidence, not a separate release or approval. See `ENGINEERING-VERIFICATION-REPORT.md` for details.

The local Java 25 JNI smoke test emitted the JVM's restricted-native-access warning for `System.load`; it completed successfully. Later Java runtime versions have not been verified and may require an explicit native-access launch option.

The former `NoiseBasedChunkGenerator` mixin was diagnostic only: it called `TerrainAnalyzer.analyze` at the end of `buildSurface`. Source inspection found no code that applied its detached height-modification output to Minecraft chunks, and no `TerrainCommitter` implementation. The mixin and its configuration were intentionally removed when observation moved to Fabric's generated-chunk event. The previously reported misplaced wood and unusually tall birch symptoms remain unreproduced, and their root cause is unknown. The existing test server world and its EULA file were preserved; isolated copies were used for world-generation comparisons.

## Project layout

```
com.astryon.lte
├── chunk/       task lifecycle, bounded queue, immutable result handoff
├── terrain/     generated-height snapshot and CPU surface diagnostics
├── generation/  hybrid diagnostic task routing and fallback
├── gpu/         JNI bridge and device scheduling
├── platform/    native platform detection, extraction, and loading
├── benchmark/   backend benchmarks and profile selection
├── events/      generated-chunk observation and server lifecycle
└── monitor/     CPU/GPU workload, latency, and fallback statistics
```

LTE is MIT licensed.
