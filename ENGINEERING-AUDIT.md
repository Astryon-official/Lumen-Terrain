# Lumen Terrain 2.0.0 engineering audit

> **Versioning correction:** The 2.0.1 heading, version strings, build results, and approval statement below are preserved records of an earlier candidate and its CI run. They were premature metadata for the intended **2.0.0** (short **2.0**) Minecraft 26.4 version, not a separate release. They do not constitute separate release approval. The corrected 2.0.0 GPU dispatch and four-platform CI are verified as documented in `ENGINEERING-VERIFICATION-REPORT.md`; manual client gameplay and final release approval remain pending.

## Root causes

### Historical mixin and reported tree symptoms

The former `NoiseBasedChunkGeneratorMixin` injected at the tail of Minecraft 26.3 `buildSurface` and called `TerrainAnalyzer.analyze(chunk)`. That was a diagnostic hook. The old CPU/OpenCL code produced a detached `heightModification` buffer (`+2` for flat columns, `0` otherwise), but repository source inspection found no `TerrainCommitter`, block setter, or other path that copied that buffer into a Minecraft chunk. The earlier claim that LTE inserted blocks above terrain was unsupported and has been corrected. The mixin and `lumen-terrain-engine.mixins.json` were intentionally removed when chunk observation moved to Fabric's generated-chunk event.

The reported misplaced wood and unusually tall birch symptoms have not been reproduced in the saved test world or comparison runs. Their root cause is unknown. Repository source inspection does not show LTE writing blocks or tree settings, but that inspection does not experimentally prove world parity or explain the reported symptoms.

The first read-only observer implementation still had a side effect: `ChunkAccess.getHeight(WORLD_SURFACE_WG, ...)` primes and stores the heightmap when it is absent. A paired-world comparison exposed the added heightmap entry. The current code no longer calls this API. It reads an already-present heightmap through `getHeightmaps()` and `Heightmap.getHighestTaken()`, or scans block states with the exact `WORLD_SURFACE_WG` predicate when no suitable map exists. It does not insert a heightmap.

## Current generation and hybrid compute design

- `ServerChunkEvents.CHUNK_GENERATE` observes a generated `LevelChunk`. It copies a 256-column height snapshot; no `ChunkAccess` reference goes to workers.
- LTE no longer has a generation mixin. Source inspection finds no block, heightmap, biome, structure, or feature mutation call in the observer/compute path. Workers and native code write detached output buffers. This is a code-review finding, not proof that complete vanilla and LTE world outputs are identical.
- The diagnostic computes per-column L1 height gradients against in-chunk +X/+Z neighbors. Java, native CPU, and OpenCL produce the same integer output. This does not replace or accelerate vanilla terrain calculations.
- CPU and GPU have separate task queues and worker pools. `auto` assigns independent tasks by measured capacity, queue pressure, and current worker/device load. `gpu` gives GPU tasks preference while CPU workers continue handling separate tasks. `cpu` disables GPU routing. A task is assigned once; failed GPU work falls back to CPU.
- A CPU worker is configured by `workerThreads`; LTE adds one GPU worker per schedulable device. The native scheduler distributes GPU tasks over multiple healthy devices. Queue capacity covers queued and active tasks; a full queue computes the diagnostic inline on CPU.
- Status telemetry reports generated chunks observed, actual CPU/GPU result counts, CPU/GPU throughput, CPU pool and host load, per-device dispatch count, throughput and utilization, queue latency, GPU fallbacks, queue-full fallbacks, and observed CPU/GPU overlap. Device discovery alone is not reported as GPU work.

### Observer performance and generation-thread work

The observer copies 256 height values into a new detached snapshot for each generated chunk. If the suitable `WORLD_SURFACE_WG` heightmap is already present, it reads those column values. If no suitable heightmap is available, it scans block states by column over the chunk's build-height range until it finds a surface; in that case the scan can require many block-state reads. Snapshot extraction is synchronous in the generated-chunk callback and therefore adds some work to the generation thread. Once enqueued, the diagnostic calculation runs on a worker. If the bounded queue is full, LTE calculates the small diagnostic inline on CPU instead of dropping the observation. The inline fallback can add callback time under queue pressure. These are implementation costs and possible latency effects; they do not demonstrate changed terrain output.

## Live dedicated-server verification

The test server was `/home/transporteverything/Lumen-Terrain-Test-Server`. Its `world/` and `eula.txt` were hashed before and after the work and matched. Its existing `eula=true` was already present; it was not changed. The previous mod JAR was saved beside the server, and the updated 2.0.0 JAR was installed in `mods/`. All generated-world tests ran in isolated copies with fresh world folders.

Vanilla-only and LTE test worlds used Minecraft 26.3, Fabric Loader 0.20.1, Fabric API 0.166.2+26.3, Java 25, seed `637194882041`, normal world type, structures enabled, view distance 4, and simulation distance 2. The baseline had Fabric API but no LTE. Both servers located `minecraft:birch_forest` at `[832, 64, -448]` and force-loaded the same 16-chunk area with `forceload add 800 -480 863 -417`.

The final JAR's shutdown telemetry recorded 65 generated chunks observed and analyzed, 14 successful OpenCL dispatches, 51 CPU results, 10 CPU/GPU overlap observations, zero GPU fallbacks, and zero queue-full fallbacks. The device was an Intel UHD Graphics 630. CPU and GPU workers were both active during this real generated-chunk workload, and each task was dispatched to only one backend. This confirms concurrent diagnostic processing; it does not mean LTE accelerated Minecraft's terrain generation. The final JAR SHA-256 was `93ad8b3b5eaed7e51907d6e5ea4117d25944ecae0a6547649a6fa27abc56cc04`.

The updated observer created no heightmap keys absent from the vanilla chunk set: all 1,429 chunk records present in each test world had matching heightmap key sets. The implementation has no mutation path for blocks, biomes, structures, or features. The NBT comparator includes block sections, heightmaps, biomes, structures, block entities, and scheduled ticks, and ignores only the per-chunk `LastUpdate` game-time field.

**Exact world parity was not established.** The final JAR comparison against the saved first vanilla world reported a mismatch at `minecraft/overworld`, chunk `(2, 14)`, `Heightmaps.WORLD_SURFACE[34]`; the comparator exits nonzero on a mismatch. In the earlier paired comparison, 86 of 1,429 chunk records differed. A second vanilla-only run with the same seed and settings differed from the first in 89 of 1,429 records. Observed differences included block-state sections, heightmaps, light data, and tick data; the examined field differences did not include biome or structure fields. Since the vanilla-only repeats also differed, these independent-server runs do not isolate an LTE-caused difference and cannot support a parity claim. The cause of run-to-run output variation was not isolated. Static source inspection finds no write path from LTE's observer/compute pipeline into chunk generation data, but neither that inspection nor these non-matching comparisons prove complete vanilla equivalence.

The tested birch forest worlds each contained birch-log vertical runs up to 7 blocks. The tested area did not reproduce an unusually tall birch trunk. Birch log counts and positions varied across independent runs, including vanilla-only runs, so exact tree-placement equality is not shown. The reported misplaced-wood issue was not reproduced at a specific saved coordinate; its root cause remains unknown. Source inspection finds no LTE code path that writes or relocates wood.

The read-only height snapshot is now implemented without lazy heightmap creation. The original test server world is preserved. `ENGINEERING-AUDIT.md` documents the comparison limitation; no exact vanilla parity claim is made.

### Local native artifact

`native/artifacts/linux-x86_64/LumenTerrainEngine.so` is a prebuilt, untracked local artifact. It is not needed to compile LTE or to build/run the native CMake tests; those use source and build output in a separate build directory. Gradle does consume this file when assembling a local Linux JAR, staging it as `native/linux-x86_64/libLumenTerrainEngine.so`. The GitHub Actions workflow independently builds a Linux x86-64 library in its matrix job, uploads it, then downloads and stages the matrix binaries for final JAR assembly; it does not rely on this local file being committed. Recommendation: leave the local file in place, but exclude it from any eventual approval commit unless checking in a generated binary is explicitly intended. Since it is untracked, a future `git add -A` would include it unless specifically excluded.

## Build and automated tests

### Native CI handover status (2026-11-26)

The prepared workflow targets Windows x86-64 (`windows-2025`), Linux x86-64 (`ubuntu-24.04`), Linux ARM64 (`ubuntu-24.04-arm`), and macOS ARM64 (`macos-15`). It verifies the runner architecture, configures JNI from the Java 25 JDK, builds each library, runs CTest and the Java unit tests on every target, and uploads each target binary. Windows uses the Visual Studio x64 generator. Windows ARM64 and macOS x86-64 are deliberately excluded. This workflow has not yet been run on GitHub; hosted runner results remain pending.

Every target builds and runs `LTE_CPU_Test`, compiled from production `CpuCompute.cpp` but isolated from the shared JNI/OpenCL library, so it works on CPU-only Windows runners without `OpenCL.dll`. Linux and macOS additionally run the full `LTE_Test` harness; Linux jobs install `ocl-icd-opencl-dev`, while macOS uses the system OpenCL framework. All targets run `./gradlew test`. Hosted runners do not provide physical GPUs, so they validate build and CPU behavior; they can validate OpenCL equivalence only if a usable device happens to be present. They do not replace physical hardware tests.

The native Windows x86-64 build uses vendored Khronos headers and `native/third_party/opencl.def`. CMake asks the Visual Studio x64 toolchain's `lib.exe` to generate a COFF OpenCL import library, then links `LumenTerrainEngine.dll`. Required local tools are CMake 3.20+, Visual Studio C++ x64 build tools (`cl.exe` and `lib.exe`), and a Java 25 JDK with JNI headers. The OpenCL runtime loader (`OpenCL.dll`) and GPU device ICDs are runtime dependencies supplied by installed Intel/NVIDIA drivers, not bundled in the mod. The isolated CI CPU test does not need those drivers. The physical Windows Laptop test must confirm the Intel UHD and NVIDIA RTX 2050 drivers expose compatible OpenCL devices.

Linux x86-64 has been exercised on Home Server 1 with Intel UHD Graphics 630 and passed the native CPU/OpenCL exact-output test. Linux ARM64 CI needs the Ubuntu ARM64 runner and `ocl-icd-opencl-dev`; no local ARM64 hardware test is planned. macOS ARM64 CI uses the Apple Silicon runner and system OpenCL framework; Apple marks OpenCL deprecated, and the workflow must verify compilation plus CPU/fallback behavior rather than assume a GPU is available.

The platform detector and bundled resource-path mapping have unit coverage for all four targets and reject Windows ARM64 and macOS x86-64. A missing-resource test verifies extraction returns unavailable without leaving a partial directory, allowing the Java fallback to remain active. Gradle native staging clears its previous generated staging directory before copying current artifacts. `tools/verify_native_jar.py` validates ZIP integrity, exactly one non-empty native file for each supported target, no duplicate native entries, and no additional native resources. Its five Python unit tests cover valid, missing, extra/unsupported, empty, and duplicate entries.

Each matrix job uploads its platform binary before tests, plus Java and CTest reports even when tests fail. This makes failure outputs inspectable. The assembly job requires all matrix jobs to succeed; it downloads only `native-*` artifacts into a temporary CI directory, stages their binaries, builds the runtime JAR, runs the strict verifier, and uploads the final artifact only after verification. The final artifact is named `lumen-terrain-engine-cross-platform`; per-target files are `native-<platform-id>`, with `test-reports-<platform-id>` reports. Download the final JAR from the successful run's **Actions → Native Multi-Platform Build → Artifacts** section and inspect it with:

```sh
python3 tools/verify_native_jar.py lumen-terrain-engine-2.0.0.jar
unzip -l lumen-terrain-engine-2.0.0.jar | grep '^ *[0-9].* native/'
```

#### Physical hardware checks

Linux x86-64 on Home Server 1, from the repository root and with the Intel UHD Graphics 630 driver/OpenCL runtime installed:

```sh
cmake -S native -B native/build -DCMAKE_BUILD_TYPE=Release -DLTE_JAVA_HOME="$JAVA_HOME"
cmake --build native/build --config Release --parallel
ctest --test-dir native/build --build-config Release --output-on-failure
./native/build/LTE_Test
```

Record the enumerated device name, exact CPU/OpenCL comparison, fallback results, and final `RESULT`. To exercise the mod observer, use a disposable Fabric 26.3 server/world with the locally built JAR; set `backend=gpu`, generate new chunks, then record the LTE shutdown counts. Do not use the preserved test world for this check.

Windows x86-64 on the Laptop, open **Developer PowerShell for Visual Studio** with the x64 toolchain selected, set `JAVA_HOME` to a Java 25 JDK, and confirm Intel and NVIDIA drivers with OpenCL support are installed:

```powershell
cmake -S native -B native/build -A x64 -DCMAKE_BUILD_TYPE=Release -DLTE_JAVA_HOME="$env:JAVA_HOME"
cmake --build native/build --config Release --parallel
ctest --test-dir native/build --build-config Release --output-on-failure
native/build/Release/LTE_Test.exe
```

Record whether OpenCL enumerates both the Intel UHD and NVIDIA RTX 2050, the exact comparison result per device, and any device-specific failures/fallback. If only one device appears, check its vendor driver/runtime before treating the other GPU as tested. Use a disposable Fabric server/world for the observer check, set `backend=gpu`, generate fresh chunks, and record shutdown telemetry. The Windows native test requires `OpenCL.dll`; the DLL and vendor ICDs come from GPU drivers and are not bundled with LTE.

#### Remaining tasks

1. After explicit approval, publish the reviewed working-tree changes to `main` to trigger the workflow, or use the workflow's manual dispatch once the approved workflow file is on GitHub.
2. Review all four matrix jobs, per-platform build/test artifacts, JAR verifier output, and the final JAR artifact from the first Actions run. Resolve any runner-specific failures before treating the bundle as ready.
3. Run the documented Windows Laptop GPU checks for Intel UHD and NVIDIA RTX 2050. Linux x86-64 native test has passed locally on Home Server 1; use the documented commands for future repeat verification.
4. Load-test the assembled JAR on Linux x86-64 and Windows x86-64 using disposable server worlds. Linux ARM64 and macOS ARM64 remain CI-only targets and should be reported without claims of physical-device validation.

#### Publish and trigger after approval

No publish or workflow dispatch has been performed. After approval of the entire current working tree, review it and then run on the existing `main` branch:

```sh
git status --short
git diff --check
git add -A
git diff --cached --check
git diff --cached --stat
git commit -m "Prepare four-platform native CI for LTE 2.0.0"
git push origin main
```

`git add -A` stages all current modifications and untracked files, including the pre-existing Linux native artifact, so use those commands only if approval covers the full listed working tree. A push to `main` that includes the workflow or one of its configured paths starts the workflow automatically. If the workflow file has already been pushed and a manual run is preferred, use GitHub **Actions → Native Multi-Platform Build → Run workflow → main** instead of dispatching a second run. Then download the named artifacts from that run as described above.

#### Commands

Linux x86-64 / ARM64 or macOS ARM64 configure, build, and test:

```sh
cmake -S native -B native/build -DCMAKE_BUILD_TYPE=Release -DLTE_JAVA_HOME="$JAVA_HOME"
cmake --build native/build --config Release --parallel
ctest --test-dir native/build --build-config Release --output-on-failure
native/build/LTE_Test
```

Windows x86-64 from a Visual Studio x64 developer shell with Java 25 available:

```powershell
cmake -S native -B native/build -A x64 -DCMAKE_BUILD_TYPE=Release -DLTE_JAVA_HOME="$env:JAVA_HOME"
cmake --build native/build --config Release --parallel
ctest --test-dir native/build --build-config Release --output-on-failure
native/build/Release/LTE_Test.exe
```

The Windows `LTE_Test.exe` invocation requires `OpenCL.dll` from a compatible GPU driver installation. It is not expected to run on GPU-less hosted Windows CI; `ctest` there runs the CPU-only native test. Full Java and local JAR build command:

```sh
./gradlew test build --rerun-tasks --console=plain --no-daemon
```

The local JAR produced here contains the available Linux x86-64 artifact only; the four-platform JAR is assembled by the GitHub Actions artifact-assembly job. The version remains `2.0.0`; no branch, commit, or push was made. The existing test server world was not accessed or modified.

### Passed

- `./gradlew test build --rerun-tasks --console=plain --no-daemon` — passed with 17 Java tests. Coverage includes queue capacity/lifecycle, deterministic diagnostics, CPU fallback, configured-vs-actual backend reporting, hybrid routing policy, supported/unsupported platform mapping, and missing native-resource handling.
- `cmake -S native -B /tmp/lte-native-build -DCMAKE_BUILD_TYPE=Release -DLTE_JAVA_HOME="$JAVA_HOME" && cmake --build /tmp/lte-native-build --config Release --parallel && ctest --test-dir /tmp/lte-native-build --build-config Release --output-on-failure` — passed on Linux x86-64, two CTest tests (portable CPU test plus full native/OpenCL harness).
- `/tmp/lte-native-build/LTE_Test` — passed on the Linux x86-64 host with Intel UHD Graphics 630. It enumerated one OpenCL device, reported exact CPU/OpenCL equality with zero mismatches, and passed resource ownership and shutdown/reinitialize checks.
- `python3 -m unittest discover -s tools/tests -p 'test_*.py' -v` — all five JAR-verifier unit tests passed (valid four-file bundle, missing file, unexpected/unsupported file, empty file, and duplicate path).
- PyYAML parsed `.github/workflows/native-build.yml`; Fabric metadata JSON validation and `git diff --check` passed.
- `jar tf build/libs/lumen-terrain-engine-2.0.0.jar` — local JAR contains `native/linux-x86_64/libLumenTerrainEngine.so`. It contains only the one native artifact available locally; the exact-four verifier is exercised against synthetic archives by unit tests and will check the assembled CI JAR after Actions runs.
- `python3 tools/compare_generated_worlds.py /tmp/LTE-26.3-hybrid-parity-vanilla/hybrid-parity /tmp/LTE-26.3-final-hybrid-lte/final-hybrid` — reported the mismatch at chunk `(2, 14)`, `Heightmaps.WORLD_SURFACE[34]` (exit 1, expected for unequal snapshots; this is not a passing parity result).
- Fabric metadata JSON validation, Python syntax validation for the comparator, and `git diff --check` passed.

### Not verified

- Windows x86-64, Linux ARM64, and macOS ARM64 native builds were not run here. Other GPU drivers/devices were not tested.
- The new GitHub Actions matrix has not yet been executed remotely; its platform builds, CTest runs, and cross-platform JAR artifact assembly are pending the first workflow run.
- Windows laptop GPU validation for both Intel UHD and NVIDIA RTX 2050 remains pending.
- Exact generated-world parity remains unverified because repeated vanilla-only runs differed under the current independent-server comparison procedure.
- The misplaced wood symptom and unusually tall birch symptom were not reproduced in the user's original world.

## Reproduction commands

Build and run the Java suite:

```sh
./gradlew test build --console=plain --no-daemon
```

Build and run native tests:

```sh
cmake -S native -B /tmp/lte-native-build -DCMAKE_BUILD_TYPE=Release
cmake --build /tmp/lte-native-build --config Release --parallel
/tmp/lte-native-build/LTE_Test
```

Compare two saved worlds:

```sh
python3 tools/compare_generated_worlds.py VANILLA_WORLD LTE_WORLD
```

The project version remains `2.0.0`. No commit or push was made.

### Documentation review and verification rerun (2026-11-26)

- README and this audit now describe the historical mixin as diagnostic-only, state its removal was intentional, remove the unsupported terrain-committer explanation, and say the wood/tree reports remain unreproduced with unknown cause. They explicitly separate source inspection from experimental parity evidence.
- Observer cost is documented: per-chunk allocation/copy of 256 heights, possible full-height block-state scan without a suitable heightmap, synchronous extraction on the generation callback, and inline CPU diagnostics when the queue is full.
- `native/artifacts/linux-x86_64/LumenTerrainEngine.so` remains present and unchanged (139,600 bytes; SHA-256 `19ce87df6f3d41447ea895a6e2d278c61cae6ffe825c471b7f0eec7d368616f4`). It is unnecessary for source compilation and CMake tests, but Gradle uses it for local Linux JAR packaging. CI builds and packages its own Linux binary. Recommend excluding this generated local file from any future commit unless a checked-in binary is explicitly intended.
- `./gradlew test build --rerun-tasks --console=plain --no-daemon` — passed; 17 tests, 0 failures/errors/skips.
- `cmake --build /tmp/lte-native-build --config Release --parallel`, CTest, and `/tmp/lte-native-build/LTE_Test` — passed; 2 CTest tests and Intel UHD Graphics 630 CPU/OpenCL exact-output and native recovery checks.
- `python3 -m unittest discover -s tools/tests -p 'test_*.py' -v` — 5 verifier unit tests passed. Fabric metadata JSON, workflow YAML, and `git diff --check` passed.
- Running the strict verifier against the local `build/libs/lumen-terrain-engine-2.0.0.jar` correctly failed because that local JAR contains Linux x86-64 only and lacks the Windows x86-64, Linux ARM64, and macOS ARM64 binaries. The four-platform JAR can only be verified after those CI artifacts are assembled; the workflow has not been triggered.

### Latest focused verification (2026-12-10)

The dated 2026-11-26 totals above are historical results from that verification pass. The later lifecycle and scheduler regression work was rerun on the current working tree:

- Gradle Java suite: 30 tests passed, with 0 failures, errors, or skips.
- Python strict native-JAR verifier suite: 6 tests passed.
- Native CMake build and CTest: passed, 2/2 tests.
- Linux x86-64 native CPU/OpenCL integration: passed on Intel UHD Graphics 630 with zero output mismatches, including resource ownership and shutdown/reinitialize checks.
- Strict verification of the local runtime JAR still correctly rejects it because Windows x86-64, Linux ARM64, and macOS ARM64 binaries are unavailable locally. No CI workflow was triggered; the current four-platform builds and assembled JAR remain unverified.

The focused follow-up adds regression coverage for worker restart/interruption, queue shutdown admission and draining, native device-index pinning/failover, throughput-weighted device selection, and worker-before-native shutdown ordering. See `ENGINEERING-VERIFICATION-REPORT.md` for the detailed test commands, implementation findings, readiness status, and remaining CI-only checks. At that stage, overall 2.0.0 release approval remained pending.

## Minecraft 26.4 compatibility update (Lumen Terrain 2.0.1)

### Version and dependency decision

Lumen Terrain 2.0.1 is a Minecraft compatibility maintenance patch on the existing 2.0 line. It does not consume, replace, or assign versions to the planned VRAM integration, DRAM integration, macOS x86-64 support, machine learning, or predictive-generation milestones. No roadmap file or GitHub milestones are present in this repository; those stated future items remain future work.

Dependency versions were checked against published metadata rather than inferred:

- Mojang's version manifest lists Minecraft **26.4** as a stable release dated 2026-12-08, with Java runtime major version **25**.
- Fabric's game/loader metadata lists **Fabric Loader 0.20.1** as stable and compatible with Minecraft 26.4.
- Fabric Maven publishes **Fabric API 0.169.3+26.4**; its POM resolves successfully.
- Fabric Loom **1.19.7** is published and resolved in this build. The build now pins that tested version instead of using a moving `1.19-SNAPSHOT` selector. Gradle wrapper remains 9.8.
- `build.gradle` declares no separate Yarn/mappings artifact. Minecraft classes are resolved through Loom; the existing Mojang-named world-generation imports compile against the 26.4 dependency set.

The mod artifact version is **2.0.1**. The unchanged native engine API reports **2.0.0**; the patch changes mod/game compatibility metadata and does not change the native processing ABI or algorithm. Native extraction scoping uses the mod version.

### Minecraft 26.4 change assessment

Mojang's [Minecraft: Java Edition 26.4 release notes](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4) report Ice Caves/world-upgrade generation changes, data-pack version 129.0, resource-pack version 104.0, terrain vertex-data and packing changes, and Vulkan becoming the default graphics backend.

The relevant source assessment is:

- **World generation:** new Ice Caves and world-upgrade generation are performed by Minecraft. Fabric's [26.4 `ServerChunkEvents` source](https://github.com/FabricMC/fabric/blob/26.4/fabric-lifecycle-events-v1/src/main/java/net/fabricmc/fabric/api/event/lifecycle/v1/ServerChunkEvents.java) marks `CHUNK_GENERATE` deprecated and explicitly directs consumers to `CHUNK_LOAD`; its callback supplies a `generated` flag. LTE now uses `CHUNK_LOAD` and observes only callbacks with `generated=true`, retaining generated-only behavior. A regression test verifies that ordinary loads are ignored. LTE does not participate in biome placement, carvers, upgrades, or feature generation.
- **Heightmap/data structures:** `HeightMapBuilder` continues to read an existing heightmap or use its existing read-only block-state scan fallback. Its 26.4 compilation passed. The native interface remains a detached 256-element `int` height snapshot; no game object crosses JNI.
- **Rendering and Vulkan:** the mod declares `environment: server`, has no renderer, shader, terrain-vertex, or Vulkan integration, and does not read client render buffers. These 26.4 client rendering changes are not applicable to its current architecture.
- **Data/resource packs:** the repository contains no custom Minecraft data pack or resource pack whose format needs migration. Pack formats and world-upgrade behavior belong to Minecraft/Fabric.
- **CPU/GPU/native:** LTE's native path is OpenCL-based and processes integer height snapshots. Minecraft's client graphics backend change does not change this API. A Linux CPU/OpenCL integration run passed; other physical devices were not tested.

### Verification performed for 2.0.1 / Minecraft 26.4

- `./gradlew build -x cleanNativeStaging --rerun-tasks --console=plain --no-daemon` — **PASS**, Gradle resolved Loom 1.19.7 and the 26.4/Fabric dependency set, compiled production and tests, ran 31 Java tests (0 failures/errors/skips), and assembled `build/libs/lumen-terrain-engine-2.0.1.jar`.
- `python3 -m unittest discover -s tools/tests -v` — **PASS**, 6/6 strict native-JAR verifier tests.
- `cmake -S native -B /tmp/lte-native-verify-26.4-final -DCMAKE_BUILD_TYPE=Release -DLTE_JAVA_HOME="$JAVA_HOME" && cmake --build /tmp/lte-native-verify-26.4-final --config Release --parallel && ctest --test-dir /tmp/lte-native-verify-26.4-final --output-on-failure` — **PASS**, native build and CTest 2/2.
- `/tmp/lte-native-verify-26.4-final/LTE_Test` — **PASS** on Linux x86-64, Intel UHD Graphics 630; CPU/OpenCL outputs matched with zero mismatches, including resource and shutdown/reinitialize checks.
- Standalone `LTESmokeTest` compiled against and ran from the final 2.0.1 JAR — **PASS**: Linux x86-64 platform/resource resolution, native extraction/loading, Intel OpenCL enumeration, CPU/GPU benchmarks, processing, invalid-input handling, and shutdown. It reported native API version 2.0.0, unchanged by the compatibility patch. The test extraction was isolated under `/tmp/lte-compat-smoke-final-26.4/`.
- Fabric metadata JSON — **PASS**; the built JAR contains version 2.0.1 and Minecraft `~26.4`.
- Strict verifier on the local JAR — **EXPECTED INCOMPLETE**: it rejects missing Windows x86-64, Linux ARM64, and macOS ARM64 libraries. The existing local Linux artifact was preserved; no other native binaries were fabricated.
- `git diff --check` — **PASS** after preserving the original native core's 2.0.0 API version.

The latest CMake build emitted existing unused JNI-parameter/`g_sink` warnings and deprecation warnings for OpenCL extension/queue APIs; the build and tests passed. The Java 25 smoke test also emitted the JVM restricted-native-access warning for `System.load`; the call succeeded, but later JDK releases may require an explicit native-access launch option.

The 26.4 compile exposed the Fabric `CHUNK_GENERATE` deprecation. It was not treated as cosmetic: the Fabric API source documents `CHUNK_LOAD` as its replacement. The observer/event registration was updated accordingly; the new test covers the non-generated load guard. The forced rebuild no longer emitted the Java deprecated-API note for `LTEServerEvents`.

### Final verification and remaining limitations

### Final four-platform CI verification (2026-12-10)

Commit [`b97bb5398de98358d2ded2dbc2e85c24867d0038`](https://github.com/Astryon-official/Lumen-Terrain/commit/b97bb5398de98358d2ded2dbc2e85c24867d0038) passed workflow [48653098222](https://github.com/Astryon-official/Lumen-Terrain/actions/runs/48653098222). All matrix targets passed their runner-architecture check, CMake configuration/build, native CTest, and Java test steps:

| Target | Native CTest | Java tests | Result |
|---|---:|---:|---|
| Windows x86-64 | 1/1 CPU-only test | 31/31 | PASS |
| Linux x86-64 | 2/2 | 31/31 | PASS |
| Linux ARM64 | 2/2 | 31/31 | PASS |
| macOS ARM64 | 2/2 | 31/31 | PASS |

The assembly job passed its Python verifier tests, built the runtime JAR, passed strict verification for exactly the four supported non-empty native resource paths, and uploaded `lumen-terrain-engine-2.0.1.jar`. The downloadable artifact is [here](https://github.com/Astryon-official/Lumen-Terrain/actions/runs/48653098222/artifacts/16458324025); its SHA-256 is `91d875745f2166fb90ce0ed8691095c92525d81f0f097bed1cb7aa369b3d5cf2`. The downloaded artifact was independently run through `tools/verify_native_jar.py`, which passed with exactly the four required entries.

The local strict verifier's earlier rejection remains expected for the local-only JAR, which has only Linux x86-64; the actual Actions artifact contains all four libraries. Windows CI runs the CPU-only CTest because hosted Windows lacks a guaranteed OpenCL runtime. Linux ARM64 and macOS CTest pass but do not imply physical GPU availability.

### Remaining limitations and release assessment

- **RELEASE APPROVED for Lumen Terrain 2.0.1's automated Minecraft 26.4 build/test/package requirements.** All four CI targets, Java tests, native tests, strict four-library JAR validation, and artifact upload passed.
- No disposable Minecraft 26.4 server/world was available, so no live 26.4 runtime or generated-world behavior was tested. The existing test server/world was left untouched.
- Physical Windows Intel/NVIDIA, Linux ARM64, and macOS ARM64 hardware remains untested. Hosted CI validates builds/tests, not physical GPU drivers. Java versions later than 25 are also unverified.
- Exact vanilla terrain parity is not established. The reported misplaced-wood/tall-tree symptoms remain unreproduced and unexplained.
- GitHub annotations warn that `actions/setup-java@v4` is deprecated and Node.js 20 actions are being forced to Node.js 24. These were non-fatal; the workflow passed. Plan a separate workflow maintenance update.

The implementation was pushed to `main`; no manual workflow dispatch was used.

## Current 2.0.0 GPU-dispatch verification (2026-12-11)

The earlier 2.0.1-labeled CI approval above is historical and does not approve the corrected 2.0.0 source. The JNI dispatch failure was caused by passing `(deviceIndex, x, z, heightmap)` through a positional method reference whose native contract is `(x, z, deviceIndex, heightmap)`. For chunk `(1000, 1000)`, native therefore received device index `1000` and coordinates `(0, 1000)`. `DeviceProcessor` now uses the native argument order, with a regression test that checks both chunk coordinates and native device index. Detailed error logging was also added at Java/JNI/native failure boundaries.

The corrected local 2.0.0 JAR passed the Java suite (33/33), native CTest (2/2), the native OpenCL dispatch/equivalence harness, Python verifier tests (6/6), and packaged JNI smoke test. On the isolated Minecraft 26.4 server, Intel UHD Graphics 630 completed 12 GPU dispatches across 162 observed chunks, with 150 CPU analyses and zero GPU failures/fallbacks. The server was left running with 2.0.0 on port 25566; the original 26.3 server/world and its verified backup remain untouched.

The corrected current source has not run through the four-platform CI workflow. Its local Linux-only JAR correctly fails strict four-platform verification because Windows x86-64, Linux ARM64, and macOS ARM64 binaries are not available locally. No cross-platform artifact was fabricated. Gameplay-client testing and exact vanilla terrain parity remain unverified; therefore the 2.0.0 release is not approved pending the current four-platform workflow and strict artifact verification. No commit, push, or workflow run was made for this correction.

## Final cross-platform CI and packaging verification (2026-12-25)

Commit `df53a3375c28896803d1702ad095d3797c354f28` passed [GitHub Actions run 51756481088](https://github.com/Astryon-official/Lumen-Terrain/actions/runs/51756481088), attempt 2. The first attempt's macOS ARM64 job was cancelled before runner acquisition because GitHub reported hosted macOS ARM64 capacity constraints; retry attempt 2 acquired a runner and all jobs passed.

| Target | Native build | CTest | Java tests | Result |
|---|---|---:|---:|---|
| Windows x86-64 | PASS | 1/1 CPU test | 33/33 | PASS |
| Linux x86-64 | PASS | 2/2 | 33/33 | PASS |
| Linux ARM64 | PASS | 2/2 | 33/33 | PASS |
| macOS ARM64 | PASS | 2/2 | 33/33 | PASS |

The assembly job passed Python verifier tests (6/6), built the runtime JAR, verified exactly the four supported native paths with no extras, and uploaded the universal artifact. Artifact URL: `https://github.com/Astryon-official/Lumen-Terrain/actions/runs/51756481088/artifacts/17837662933`; local JAR: `/home/transporteverything/Lumen-Terrain-2.0.0-CI-verified/lumen-terrain-engine-2.0.0.jar`. JAR SHA-256: `6cdacd3f36e837e89bb2bb889d2361796d23304ac991de9801f23c6a6a7895bb`. Artifact ZIP SHA-256: `9b2e89852dfa3f4f1fd40965c1e7347306371b96a48c07a412dd6f35a240476a`, matching GitHub's artifact digest. The artifact's workflow metadata ties it to commit `df53a3375c28896803d1702ad095d3797c354f28`.

`tools/verify_native_jar.py` passed on the downloaded JAR. Its four native entries were independently inspected as Windows x86-64 PE DLL, Linux x86-64 ELF shared object, Linux ARM64 AArch64 ELF shared object, and macOS ARM64 Mach-O shared library. `fabric.mod.json` reports mod version 2.0.0, Minecraft `~26.4`, Loader `>=0.20.1`, and Java `>=25`; Gradle resolves Fabric API 0.169.3+26.4 and the workflow uses Temurin Java 25. CI built from a clean checkout and freshly produced native artifacts, so no local/stale native binary was included.

The isolated Minecraft 26.4 server's preserved verification log still reports 162 analyses, 12 successful GPU dispatches, 150 CPU analyses, zero GPU failures, and zero fallbacks. The server was not running when checked on 2026-12-25 (its screen session and port 25566 were absent); this check did not start or modify it. Its 2.0.0 JAR, test world, logs, original 26.3 server, and backup were left untouched. CI plus the prior live UHD 630 run make the candidate ready for final manual gameplay and physical checks; no official release/tag was created, and exact vanilla terrain parity remains unverified.
