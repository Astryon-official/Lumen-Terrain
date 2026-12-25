# Lumen Terrain 2.0.0 Engineering Verification Report

Date: 2026-12-10

> **Versioning correction (2026-12-11):** Later references to 2.0.1 in the historical verification and live-server entries below refer to temporary candidate metadata/artifacts, not a distinct intended release. The formal version remains **2.0.0** (short **2.0**) for Minecraft 26.4. Earlier CI success remains historical evidence for that candidate and does not verify the corrected current tree or resolve its observed GPU dispatch failure. Current GPU investigation results are recorded at the end of this report.

## 1. Executive summary

**Pre-CI readiness: READY FOR GITHUB ACTIONS.**

**Overall 2.0.0 release status: NOT APPROVED.** Readiness means the locally addressable checks and implementation blockers are resolved; it does not approve the release or claim any CI-only target has passed.

The implementation has passed local Java tests, a Linux x86-64 native CPU/OpenCL build and test, CMake CTest, JAR-verifier unit tests, Fabric metadata validation, and local Gradle JAR packaging. Source inspection finds no `TerrainCommitter`, block setter, heightmap writer, biome writer, structure writer, or feature writer in the current observer/compute path. The read-only diagnostic implementation is credible from source review.

The local Linux JAR is intentionally incomplete because it contains only the available Linux x86-64 native library. It does not satisfy the strict four-native release bundle, and the strict verifier rejects it as expected for a local-only build.

Release approval remains pending because:

- The current dirty 4-target workflow has not been executed as a newly committed/pushed current-branch CI run.
- Existing successful GitHub Actions runs ran a stale 5-target matrix that included unsupported Windows ARM64 and may not represent the current 4-target workflow.
- Windows x86-64 physical hardware remains untested.
- Linux ARM64 physical hardware is blocked as CI-only.
- macOS ARM64 physical hardware is blocked as CI-only.
- Exact vanilla terrain parity is not established.
- Focused worker lifecycle and native device-index defects were reproduced, corrected, and covered by regression tests.
- A shutdown-path gap on CPU-only or failed-event-registration startup was found and corrected: a JVM shutdown hook now stops workers before native resources, and skips native teardown if a worker remains active past the bounded stop deadline.
- The current branch remains a pre-existing dirty working tree; no commit or push was made.

## 2. Repository condition before and after testing

### Before testing

- Branch: `main`
- HEAD: `9bc725432ce053ede8b48d5d2969829c727f0af0`
- Commit subject: `Remove macOS x86_64 from build matrix; keep 5 target platforms`
- The repository was already dirty with numerous modified and added files.
- Existing work included modifications to README, ENGINEERING-AUDIT, build configuration, native sources, Java sources, tests, tools, and workflows.
- Existing deletions included the old mixin and mixin resource configuration.
- Existing untracked generated state included `native/artifacts/`.
- No existing change was discarded, reset, reverted, staged, committed, or pushed.

### After testing

- The repository remains dirty; all pre-existing work was preserved. Follow-up changes corrected lifecycle/device-index behavior and documentation, expanded regression coverage, and updated this report.
- `git diff --check` passed.
- Python validation left bytecode-cache files under `tools/__pycache__/` and `tools/tests/__pycache__/`; they were preserved, along with all pre-existing generated artifacts.
- Build outputs under `build/` were used/updated by Gradle, and native test output was generated in `/tmp/lte-native-verify-2.0.0/`.
- The focused follow-up did not modify native binaries or the existing `native/artifacts/` directory.
- The test server and its world were not accessed or modified.
- No GitHub Actions workflow was triggered manually.

## 3. Architecture findings

### Read-only observer

`TerrainGenerationObserver` runs from `ServerChunkEvents.CHUNK_GENERATE`. It:

1. Copies a 256-column height snapshot after vanilla chunk generation.
2. Queues it for worker processing.
3. Performs an inline Java CPU fallback when the bounded queue is full.
4. Never receives or returns a Minecraft chunk reference to workers.

The height snapshot path uses an existing `WORLD_SURFACE_WG` heightmap when available. If no suitable heightmap is available, it scans block states with the exact `WORLD_SURFACE_WG` opaque predicate. It does not call `ChunkAccess.getHeight`, avoiding the known lazy heightmap mutation documented by the project.

### Mutation assessment

**PASS for read-only implementation review:** source inspection found no code that commits the diagnostic gradient output to terrain.

No `TerrainCommitter` implementation, block-state mutation call, heightmap mutation call, biome mutation call, structure mutation call, or feature mutation call is present in the observer/compute path. The previous mixin and mixin configuration are absent.

This is source evidence, not a substitute for exact vanilla parity testing.

### Compute architecture

- Dedicated CPU and GPU queues are implemented.
- Queue capacity includes queued and active work.
- GPU task failure falls back to CPU.
- CPU/GPU routing uses measured scores and queue/load pressure.
- When slower GPUs are allowed, device work is rotated in proportion to measured benchmark throughput; with the setting disabled, devices below the existing relative-speed threshold are excluded from normal dispatch.
- Native CPU and OpenCL implementations calculate the same per-column L1 gradient.
- Native JNI input/output values are validated and use detached arrays.
- Device scheduler slots retain native enumeration IDs even when earlier devices are omitted due to failed or non-positive benchmarks. Numeric `gpuDevice` configuration is interpreted as the native enumeration ID.

### Native packaging

The Gradle configuration stages binaries under `native/artifacts/<platform-id>/` and copies supported files into JAR resources under `native/<platform-id>/`.

The strict release verifier requires exactly:

- `native/windows-x86_64/LumenTerrainEngine.dll`
- `native/linux-x86_64/libLumenTerrainEngine.so`
- `native/linux-arm64/libLumenTerrainEngine.so`
- `native/macos-arm64/libLumenTerrainEngine.dylib`

No unsupported or extra native entries are permitted.

## 4. Build results

| Check | Status | Evidence |
|---|---|---|
| Gradle Java tests | PASS | `./gradlew test --rerun-tasks -x cleanNativeStaging --console=plain --no-daemon`; 30 JUnit tests passed |
| Focused regressions | PASS | 13 lifecycle, queue-admission, and simulated device-scheduler tests |
| Native CMake configure/build | PASS | GCC 15.2.0, CMake 4.2.3, Java 25 JNI, OpenCL |
| Native CTest | PASS | 2/2 tests passed |
| Native CPU/OpenCL executable | PASS | Intel UHD 630; zero mismatches |
| Python JAR-verifier unit tests | PASS | 6/6 tests passed |
| Local JAR packaging | PASS | JAR built and contains Linux x86-64 native library |
| Strict local JAR verifier | FAIL (expected) | Missing Windows x86-64, Linux ARM64, and macOS ARM64 native entries |
| Fabric metadata JSON | PASS | Parsed successfully |
| `git diff --check` | PASS | No whitespace errors |

The Gradle build emitted no test failures. Compilation reported existing deprecated API usage in `LTEServerEvents`, but it did not fail the build.

The CMake native build emitted many `unused parameter` warnings and deprecation warnings for fallback OpenCL 1.2 APIs. These are non-fatal warnings but should be included in the remaining warning-cleanliness review.

## 5. Test results

### Java JUnit

The initial verification run had 17 tests. After the focused follow-ups, the latest full rerun had 30 tests, 0 failures, 0 errors, and 0 skipped.

Covered areas:

- Hybrid routing
- Platform detection
- Missing native resource fallback
- Chunk queue capacity
- Duplicate suppression
- Analysis lifecycle
- CPU fallback

### Native CTest

Two tests passed:

- `LTE_CPU_Test`
- `LTE_OpenCL_Test`

### Native executable

On the local Linux x86-64 host:

- CPU reference matched all 256 gradients exactly.
- Flat surfaces produced zero gradients.
- Full integer-range differences passed.
- Determinism passed.
- One Intel UHD Graphics 630 OpenCL device was enumerated.
- CPU and GPU outputs matched with zero mismatches.
- Device health disable/re-enable passed.
- Benchmark and post-benchmark dispatch passed.
- Rejected dispatches did not poison subsequent dispatches.
- 120 round-robin sustained dispatches passed.
- Shutdown/reinitialize passed.

### JAR verifier

All six synthetic JAR-verifier unit tests passed, including valid four-platform layout, missing and duplicate files, empty files, unsupported entries, and incorrect architecture-to-resource mapping. The local runtime JAR correctly failed strict cross-platform validation because only Linux x86-64 is available locally; no substitute native binaries were fabricated.

## 6. Hardware verification

### Verified

**Linux x86-64 — PASS**

- Host: Linux 7.0.0-43-generic
- OS: Ubuntu 26.04.1 environment
- Architecture: x86_64
- CPU: Intel Core i5-9500
- GPU: Intel UHD Graphics 630
- OpenCL: Intel OpenCL platform, one device
- RAM: 16 GB was specified for the hardware profile; system memory was not independently re-probed during this audit.

Native CPU/OpenCL equivalence passed on this hardware. The existing test server was not modified or used.

### Not verified

| Target/hardware | Status |
|---|---|
| Windows x86-64, i5-12450H + RTX 2050 + UHD | NOT TESTED; Windows laptop unavailable in this session |
| Linux ARM64 | BLOCKED locally / CI-only |
| macOS ARM64 | BLOCKED locally / CI-only |

## 7. Cross-platform CI readiness

### Current local workflow inspection

The current dirty `.github/workflows/native-build.yml` is configured for:

1. Windows x86-64
2. Linux x86-64
3. Linux ARM64
4. macOS ARM64

Windows ARM64 and macOS x86-64 are not present in the current matrix.

Positive configuration findings:

- Runner architecture is checked against the matrix `runner_arch`.
- Windows uses `-A x64`.
- Linux installs `ocl-icd-opencl-dev`.
- macOS uses the system OpenCL framework.
- CMake receives `LTE_JAVA_HOME`.
- Every matrix job runs CTest and Java tests.
- Matrix binaries are uploaded before tests complete.
- A dependent assembly job requires all matrix jobs to succeed.
- The JAR is strict-verifier checked before upload.

Potential workflow issues requiring human review:

- macOS OpenCL is deprecated and hosted devices may provide no usable GPU. The workflow correctly should treat CPU-only native behavior as valid, but this must be confirmed from an actual current run.
- Windows CI runs only `LTE_CPU_Test` and does not run the full OpenCL harness, so it cannot validate a Windows GPU runtime.
- The current workflow's assembly and strict JAR logic has unit coverage, but no current-run artifact evidence is available for this dirty workflow.

### Existing GitHub Actions evidence

Existing successful runs were observed for run IDs `33281054620` and `33281058881`, both against HEAD `9bc725432...`.

Those runs include a stale 5-target matrix with:

- Windows x86-64
- Linux x86-64
- Linux ARM64
- macOS ARM64
- Windows ARM64

They do not represent the current four-target configuration and do not satisfy the 2.0.0 matrix requirement for actual results from the reviewed working tree.

**Cross-platform CI matrix status: NEEDS INVESTIGATION / BLOCKED on a run of the current 4-target workflow.**

## 8. Performance and thread-safety findings

### Generation-thread overhead

**NEEDS INVESTIGATION under live load:** the callback synchronously performs heightmap access or block-state scanning and 256-element snapshot copying. The existing implementation is bounded by the callback and may add latency. The queue-full path also performs inline CPU diagnostic work.

Workers avoid Minecraft chunk references, so worker computation is detached. This does not accelerate vanilla terrain generation.

### Queue behaviour

The capacity counter covers queued and active work. Duplicate identity is retained until `finishChunk`. Full admission removes the duplicate/queue identity and returns the inline-fallback signal. A shared admission read lock allows concurrent producers, while pool shutdown takes its write lock to stop new submissions atomically before workers drain accepted tasks. Submissions after shutdown are rejected; the generated-chunk observer handles that rejection through its existing inline CPU fallback.

### Native resources

The native shutdown path releases per-device kernels/buffers/queues/contexts and clears device state. Native tests passed shutdown/reinitialize on Linux.

### Worker pool lifecycle

**Confirmed and fixed.** Previously `LTEWorkerPool.shutdown()` stopped and joined worker threads but retained their references in `workers`. A subsequent `start()` returned immediately because the array was non-empty. An independently interrupted worker also remained in the array and prevented replacement.

`start()` now retains still-live threads, reuses active workers, and fills missing configured CPU/GPU worker roles. `shutdown()` prunes terminated threads and clears configured counts once all workers exit. Both operations remain synchronized, and the worker queue remains drainable during shutdown.

### Device pinning

**Confirmed and fixed.** The scheduler's `Slot.index` is the native OpenCL enumeration ID, but the prior `gpuDevice` parser treated the configured number as a compacted slot-list position before assigning `pinnedDevice`. For example, with only native devices 1 and 3 schedulable, `gpuDevice=1` selected native device 3 instead of native device 1.

Benchmark exceptions previously inserted a zero-weight slot that could still be attempted as a fallback. Device table construction now omits failed and non-positive benchmark candidates while keeping native IDs in the slot records and score table. An unavailable configured native ID falls back to automatic rotation instead of accidentally pinning another compacted slot.

Automatic rotation and failover use the slot's native ID for dispatch. Simulated tests cover holes in the enumeration, pinned selection, failed benchmark exclusion, and heterogeneous fast/slow device failover. Physical heterogeneous GPU validation on the Windows laptop remains untested.

### Native/JNI boundaries

The JNI bridge validates array length and returns null on native failure. Most native methods contain safe empty/fallback behavior. One native process-level fault cannot be contained inside Java, as documented.

## 9. Bugs and potential problems

| Item | Status | Detail |
|---|---|---|
| Terrain mutation claim | PASS | No demonstrable TerrainCommitter or terrain mutation path found |
| Exact terrain parity | NEEDS INVESTIGATION | Independent and repeated-world parity remains unverified |
| Worker pool restart/interruption | PASS | Reproduced and fixed; focused lifecycle tests pass |
| Shutdown cleanup on CPU-only/event-registration failure | PASS | JVM hook stops workers on all startup paths and avoids native teardown while workers remain alive |
| Device pinning with skipped devices | PASS | Reproduced and fixed; simulated native-index tests pass |
| Throughput weighting with heterogeneous devices | PASS | Simulated 200:50 benchmarks dispatch 80:20 over 100 tasks; slow-device exclusion also covered |
| Heterogeneous-device scheduling on physical hardware | NOT TESTED | Deterministic simulated fast/slow device failover passes; actual laptop GPU pairing remains unavailable |
| Live callback block-state scan | NEEDS INVESTIGATION | Potential generation-thread cost when no surface heightmap exists |
| OpenCL resource cleanup | PASS | Linux shutdown/reinitialize test passed |
| Windows native build/runtime | NOT TESTED | Local Windows hardware unavailable |
| ARM64/macOS native build | BLOCKED physically | No local hardware; requires actual CI |
| Local JAR bundle completeness | BLOCKED | Only Linux x86-64 native artifact is available locally |

## 10. Documentation discrepancies

The README and engineering audit are generally consistent with source and local test evidence:

- They correctly describe LTE as read-only diagnostics.
- They correctly remove claims of generation acceleration.
- They correctly document exact world parity as unestablished.
- They correctly describe Linux native OpenCL verification.
- They list the current four targets in the local dirty workflow.
- README's `allowSlowDevices` description matches throughput-weighted scheduling, and its Loom version note reflects the selector resolved by this workspace.

One documentation statement that is no longer directly supportable without qualification is the claim that a previously observed CI matrix has completed the current 4-target workflow. Existing successful runs correspond to an older 5-target matrix and HEAD/workflow state.

The report and audit should not describe 2.0.0 approval as complete while live Windows and CI matrix evidence remain pending.

## 11. Remaining release blockers

1. Run the current 4-target workflow from an approved committed state or by a workflow explicitly approved for manual dispatch.
2. Verify successful Windows x86-64 CMake build, CTest, Java tests, and strict JAR assembly.
3. Verify successful Linux ARM64 build, CTest, Java tests, and packaged `.so`.
4. Verify successful macOS ARM64 build, CTest, Java tests, and packaged `.dylib`.
5. Download and run the strict JAR verifier against the cross-platform JAR artifact.
6. Run Windows laptop OpenCL testing for Intel UHD and NVIDIA RTX 2050 if the laptop is available.
7. Establish exact parity only if a defensible repeated-world methodology proves it; do not infer parity from source inspection alone.

## 12. Recommended next steps

1. Preserve this dirty working tree until the user authorizes publishing.
2. Human approval: review and publish the intended changes only, excluding unrelated user work if not approved.
3. Run the current workflow, then inspect every matrix job and JAR artifact.
4. On Windows, run native CPU/OpenCL tests with both Intel and NVIDIA devices; do not claim success if only one is detected.
5. Keep release status as `NOT APPROVED` until the four required platform runs and remaining physical verification are complete.

## Focused defect investigation (2026-12-10)

### LTE worker pool lifecycle — confirmed and fixed

**Reproduction:** start the pool, shut it down, then start it again. Before the fix, the worker thread had terminated but `workers.length` remained positive, so `start()` returned without creating a live worker. For the interruption case, interrupt the idle pool worker and wait for it to terminate, then call `start()`; the stale dead thread produced the same failure.

The pending-submission edge was separately confirmed: after shutdown returned, `ChunkQueue.addChunk()` still accepted work, but there were no workers to complete its result. The queue now closes admission before worker termination and returns the existing rejection signal; the observer computes that work inline instead of leaving a stranded task.

The correction keeps active worker references, adds replacements for terminated/interrupted roles, and clears the pool once shutdown has joined all workers. The shutdown loop's existing `running || queuedCount > 0` condition drains already queued tasks before a normal shutdown completes. Queue admission closes under an exclusive lifecycle guard before workers are signaled, so an enqueue racing with shutdown either completes admission before the close and is drained, or is rejected for inline fallback. Start/shutdown calls are serialized by their existing synchronized methods. The added concurrency test runs simultaneous callers, then verifies a final shutdown leaves no tracked live workers.

Added tests in `src/test/java/com/astryon/lte/core/LTEWorkerPoolLifecycleTest.java`:

- start → shutdown → start creates a fresh worker;
- repeated start does not duplicate workers;
- repeated shutdown is safe;
- start after idle worker interruption replaces it and processes new work;
- shutdown drains 24 pending tasks and releases outstanding queue state;
- submissions after shutdown are rejected rather than stranded without workers;
- concurrent start/shutdown callers leave no orphan workers.

**Result: PASS**, 6 tests.

### DeviceScheduler native-index correctness — confirmed and fixed

**Reproduction:** simulate native enumeration IDs 0–3 where only IDs 1 and 3 pass benchmark. Set `gpuDevice=1` and submit a task. Previously the compacted slot list was `[1, 3]`, so the parser selected `slots[1].index` and dispatched native device 3. This showed a real native-vs-scheduler index mismatch. A thrown benchmark also formerly left a zero-score slot present and potentially eligible for fallback dispatch.

Device table creation is factored through validated candidates. Failed/non-positive benchmark results are excluded, but surviving `Slot.index` values continue to identify native devices. Pinning now searches by native ID; a pin to an excluded ID returns to automatic rotation. A narrow injected dispatch function makes routing testable without native hardware.

Added tests in `src/test/java/com/astryon/lte/gpu/DeviceSchedulerIndexTest.java`:

- pinning native device 1 when IDs 0 and 2 are omitted;
- exclusion of a failed/non-positive candidate and rotation across native IDs 1 and 4;
- unavailable native pin falling back to the remaining actual native device;
- heterogeneous fast/slow device failover preserving the native IDs.

**Result: PASS**, 6 tests. Simulated routing does not replace physical Intel/NVIDIA testing.

The follow-up also replaced equal round-robin use of heterogeneous devices with smooth throughput-weighted scheduling. With synthetic benchmark scores of 200 and 50, 100 normal tasks go 80/20; setting `allowSlowDevices=false` excludes the lower-throughput device from normal work. This behavior is deterministic in simulation but has not been measured on the unavailable Windows laptop.

### Shutdown hook and native-resource ordering — confirmed and fixed

**Root cause:** the old JVM hook was installed only after successful native loading and only called native shutdown. CPU-only startup, including supported missing-library fallback, therefore had no JVM-level worker cleanup if Fabric lifecycle-event registration failed. The non-daemon worker threads could keep the JVM alive. In addition, the worker pool has a bounded five-second shutdown wait; native teardown after that timeout could race with a worker still executing native work.

**Correction:** a single shutdown hook is registered for both native and CPU-only paths. It shuts down the worker pool first, then checks whether any worker remains alive. If so, it logs and skips native teardown rather than freeing resources under a live worker. `LTEWorkerPool.hasLiveWorkers()` is covered in lifecycle tests.

**Result: PASS** for the pool state and ordering implementation. A deliberately non-returning hardware/driver call was not induced; if one occurs, the hook logs the worker and leaves process-exit resource reclamation to the OS rather than waiting forever.

### Focused files modified

- `src/main/java/com/astryon/lte/core/LTEWorker.java`
- `src/main/java/com/astryon/lte/core/LTEWorkerPool.java`
- `src/main/java/com/astryon/lte/chunk/ChunkQueue.java`
- `src/main/java/com/astryon/lte/gpu/DeviceScheduler.java`
- `src/main/java/com/astryon/lte/LumenTerrainEngine.java`
- `src/test/java/com/astryon/lte/core/LTEWorkerPoolLifecycleTest.java`
- `src/test/java/com/astryon/lte/LumenTerrainEngineShutdownTest.java`
- `src/test/java/com/astryon/lte/gpu/DeviceSchedulerIndexTest.java`
- `tools/tests/test_verify_native_jar.py`
- `README.md`
- `ENGINEERING-VERIFICATION-REPORT.md`

No workflow, server, world, native source, or `native/artifacts/` files were changed by these follow-ups. Gradle native staging remained intact; the staged Linux native binary hash matched the preserved artifact in the earlier check. All pre-existing staged/unstaged files and generated artifacts were preserved.

## Final pre-CI readiness determination (2026-12-10)

### READY FOR GITHUB ACTIONS

All locally runnable tests pass, confirmed local defects found during this work are fixed with regression coverage, strict-verifier valid/invalid synthetic cases pass, and inspection finds the current workflow internally consistent for the required four targets. No locally addressable blocker remains. The local bundle's expected strict-verifier rejection is not a CI-readiness blocker: unavailable platform libraries must be produced by their actual CI builds, not fabricated locally.

The workflow matrix parsed as exactly `windows-x86_64`, `linux-x86_64`, `linux-arm64`, and `macos-arm64`; Windows ARM64 and macOS x86-64 are excluded. All native jobs gate `assemble-jar`; that job requires exactly one runtime JAR, applies the strict verifier, and uploads only after successful verification. No workflow was modified or triggered.

| Final check | Result |
|---|---|
| Full Java suite | PASS — 30 tests; 0 failures, errors, or skips |
| Focused lifecycle, queue, and scheduler regressions | PASS — 13 tests |
| Strict JAR verifier unit tests | PASS — 6 tests |
| Native CMake build | PASS — GCC 15.2.0, CMake 4.2.3, Java 25 JNI and OpenCL |
| Native CTest | PASS — 2/2 |
| Native CPU/OpenCL integration harness | PASS — Intel UHD 630; zero CPU/GPU mismatches; resource and shutdown/reinitialize checks passed |
| Fabric metadata JSON | PASS |
| Four-target workflow matrix/dependency inspection | PASS |
| Local runtime JAR strict verification | BLOCKED as expected — missing Windows x86-64, Linux ARM64, and macOS ARM64 binaries |
| `git diff --check` | PASS |

Final commands included:

- `./gradlew test --rerun-tasks -x cleanNativeStaging --console=plain --no-daemon`
- `python3 -m unittest discover -s tools/tests -v`
- `cmake --build /tmp/lte-native-verify-2.0.0 --parallel && ctest --test-dir /tmp/lte-native-verify-2.0.0 --output-on-failure`
- `/tmp/lte-native-verify-2.0.0/LTE_Test`
- `python3 tools/verify_native_jar.py build/libs/lumen-terrain-engine-2.0.0.jar` (expected rejection: the three unavailable platform binaries are absent)
- `git diff --check`

### Remaining CI-only checks and human approval

- **Next action:** after human review and publication of only the intended changes, run the current four-target GitHub Actions workflow and inspect every platform result plus the assembled JAR verifier result.
- Windows x86-64, Linux ARM64, and macOS ARM64 builds/tests are **NOT TESTED** until that workflow succeeds. Existing successful runs are stale five-target evidence.
- Windows laptop Intel/NVIDIA OpenCL and physical Linux ARM64/macOS ARM64 validation remain unavailable; do not claim those hardware checks passed.
- Exact vanilla terrain parity and live generation-callback cost remain **NEEDS INVESTIGATION**, not CI-readiness blockers and not support claims.
- Overall 2.0.0 release status remains **NOT APPROVED** pending current four-target CI evidence and remaining release/hardware decisions. No CI was triggered during this assignment.

## Minecraft 26.4 compatibility addendum (Lumen Terrain 2.0.1)

This addendum supersedes only the 2.0.0-era readiness and pending-CI statements above; it does not change the historical 2.0.0 test results. Lumen Terrain 2.0.1 is release-approved for its automated Minecraft 26.4 build, test, and packaging requirements after the successful four-platform Actions run documented below.

### Version and implementation changes

- Selected **2.0.1** as a compatibility-only patch on the existing 2.0 line. The user's planned VRAM, DRAM, macOS x86-64, machine-learning, and predictive-generation milestones remain future work; no roadmap file or GitHub milestones are present locally.
- Verified Minecraft 26.4, Fabric Loader 0.20.1, Fabric API 0.169.3+26.4, Fabric Loom 1.19.7, and Java 25 against published metadata/resolved dependencies. No separate mappings artifact is declared; current Mojang-named sources compile under Loom.
- Updated the mod compatibility metadata and package identity to 2.0.1. The native processing ABI and algorithm remain unchanged, and the native API version remains 2.0.0.
- **New compatibility defect found and fixed:** Fabric's [26.4 `ServerChunkEvents` source](https://github.com/FabricMC/fabric/blob/26.4/fabric-lifecycle-events-v1/src/main/java/net/fabricmc/fabric/api/event/lifecycle/v1/ServerChunkEvents.java) marks `CHUNK_GENERATE` deprecated and explicitly directs callers to `CHUNK_LOAD`. The listener now uses `CHUNK_LOAD` and only observes callbacks with `generated=true`; a regression test proves ordinary chunk loads are ignored. This preserves the generated-only observer design.
- Mojang 26.4 changes to Ice Caves/world upgrades are performed by Minecraft and are only observed by LTE. LTE has no client renderer, terrain vertex-buffer, shader, Vulkan, or custom data/resource-pack integration; no code changes were needed for those unrelated client/pack systems.

### 26.4 verification results

| Check | Result |
|---|---|
| `./gradlew build -x cleanNativeStaging --rerun-tasks --console=plain --no-daemon` | PASS — 31 Java tests, 0 failures/errors/skips; final 2.0.1 JAR assembled |
| Python native-JAR verifier tests | PASS — 6/6 synthetic valid/invalid archive cases |
| Fresh native CMake build | PASS — Linux x86-64, GCC 15.2.0, Java 25 JNI and OpenCL |
| CTest | PASS — 2/2 |
| Native CPU/OpenCL integration | PASS — Intel UHD 630; zero output mismatches, ownership and shutdown/reinitialize checks passed |
| Final-JAR JNI smoke test | PASS — resource resolution/extraction, native load, CPU/GPU benchmarks and processing, invalid inputs, shutdown |
| Fabric metadata in JAR | PASS — version 2.0.1, Minecraft `~26.4` |
| Strict verifier on local final JAR | EXPECTED INCOMPLETE — rejects absent Linux ARM64, macOS ARM64, and Windows x86-64 binaries; Linux binary is the only local native artifact |
| Four-target 26.4 Actions run | PASS — all four builds, tests, strict JAR verification, and artifact upload passed |
| Live 26.4 world test | NOT TESTED — no disposable 26.4 server/world environment was available |

The Java smoke test emits JDK 25's restricted-native-access warning for `System.load`, although native loading and all smoke assertions succeed. The C++ build emits unused JNI parameter/`g_sink` and deprecated OpenCL API warnings. The Java deprecation note for Fabric's chunk event disappeared after migrating to `CHUNK_LOAD`. Later JDK versions are not verified and may require an explicit native-access launch option.

### Correction to earlier CI narrative

GitHub run [48522337214](https://github.com/Astryon-official/Lumen-Terrain/actions/runs/48522337214) completed successfully on `main` at `d5056c4065112f0e512de1d8d4cd2fb24f1c082a`. Its four successful native jobs were `windows-x86_64`, `linux-x86_64`, `linux-arm64`, and `macos-arm64`; its assembly job and strict four-library JAR verification also passed. This supersedes earlier point-in-time statements in this report that no four-target run existed or that the only successful run was the stale five-target matrix. It verifies Minecraft 26.3, not this 26.4 candidate.

### Final Minecraft 26.4 Actions verification

The 2.0.1 implementation commit [`b97bb5398de98358d2ded2dbc2e85c24867d0038`](https://github.com/Astryon-official/Lumen-Terrain/commit/b97bb5398de98358d2ded2dbc2e85c24867d0038) completed workflow [48653098222](https://github.com/Astryon-official/Lumen-Terrain/actions/runs/48653098222) with overall **success**. Downloaded per-target XML and CTest logs confirm:

| Target | Native CTest | Java JUnit | Workflow result |
|---|---:|---:|---|
| Windows x86-64 | 1/1 CPU test | 31 passed, 0 failed/errors/skipped | PASS |
| Linux x86-64 | 2/2 | 31 passed, 0 failed/errors/skipped | PASS |
| Linux ARM64 | 2/2 | 31 passed, 0 failed/errors/skipped | PASS |
| macOS ARM64 | 2/2 | 31 passed, 0 failed/errors/skipped | PASS |

The assembly job's 6 Python verifier tests passed, the strict verifier accepted exactly the four required resources, and the final JAR upload succeeded. The artifact `lumen-terrain-engine-2.0.1.jar` is [available from this run](https://github.com/Astryon-official/Lumen-Terrain/actions/runs/48653098222/artifacts/16458324025). Its SHA-256 is `91d875745f2166fb90ce0ed8691095c92525d81f0f097bed1cb7aa369b3d5cf2`. Downloading it locally and rerunning `python3 tools/verify_native_jar.py` also passed:

```text
native/linux-arm64/libLumenTerrainEngine.so
native/linux-x86_64/libLumenTerrainEngine.so
native/macos-arm64/libLumenTerrainEngine.dylib
native/windows-x86_64/LumenTerrainEngine.dll
```

Windows CTest is CPU-only because hosted Windows does not guarantee OpenCL; the Linux ARM64 and macOS results do not imply physical GPU testing. Non-fatal workflow annotations report `actions/setup-java@v4` deprecation and Node.js 20 actions being forced to Node.js 24.

### Remaining limitations and modified files

- **RELEASE APPROVED for the automated Minecraft 26.4 build/test/package requirements.** All four CI targets, Java tests, native tests, strict four-library JAR validation, and artifact upload passed. No manual dispatch was used.
- No live Minecraft 26.4 world was run because a disposable 26.4 server/world environment was not available. Existing server/world state was not accessed. Exact vanilla parity remains unestablished; misplaced-wood/tall-tree reports remain unexplained.
- Physical Windows Intel/NVIDIA, Linux ARM64, and macOS ARM64 hardware was unavailable. CI does not verify physical GPU driver behavior. Java versions later than 25 are also unverified.
- Modified tracked files for the 26.4 update: `ENGINEERING-AUDIT.md`, `README.md`, `gradle.properties`, `native/CMakeLists.txt`, `native/src/test.cpp`, `src/main/java/com/astryon/lte/LumenTerrainEngine.java`, `src/main/java/com/astryon/lte/events/LTEServerEvents.java`, `src/main/java/com/astryon/lte/events/TerrainGenerationObserver.java`, `src/main/java/com/astryon/lte/gpu/LTENative.java`, `src/main/resources/fabric.mod.json`, `src/test/java/com/astryon/lte/events/TerrainGenerationObserverTest.java`, `tools/smoketest/LTESmokeTest.java`, `tools/smoketest/run_smoke.bat`, and `tools/stresstest/run_stress.bat`.

`ENGINEERING-VERIFICATION-REPORT.md` was included because the task explicitly required final evidence. `PUBLICATION-REVIEW.md`, `native/artifacts/`, Python cache directories, and the earlier local smoke extraction remain untracked and preserved. The final smoke run used `/tmp`. `native/src/LTE.cpp` and `.github/workflows/native-build.yml` remain unchanged.

## Live Minecraft 26.4 server test (2026-12-10)

**Runtime assessment: STARTUP PASS; generated-chunk observation and CPU diagnostics PASS; OpenCL dispatch FAIL; player gameplay NOT TESTED.** The earlier automated CI approval remains valid for the build/test/package matrix, but it does not establish full live runtime compatibility or successful GPU terrain dispatch.

### Preservation and installation

- The named 26.3 test server was already stopped when inspected. Shell history shows it was launched directly with `java -Xms2G -Xmx4G -jar fabric-server-mc.26.3-loader.0.20.1-launcher.1.1.2.jar nogui`; no clean-stop record appears in its final log. No process for that installation was running, so no stop command was sent.
- A different detached `mc` screen session was an active server rooted at `Main Minecraft Server (26.3)` on port 25565. It was identified as unrelated and left untouched.
- Full backup: `/home/transporteverything/Lumen-Terrain-Test-Server-26.3-backup-20261210T223024Z`. All 321 filesystem entries were verified against the source by type, permissions, symlink target, size, and SHA-256 for regular files. The original installation still matched the backup byte-for-byte after testing. No restore boot was attempted.
- Separate test installation: `/home/transporteverything/Lumen-Terrain-Test-Server-26.4`, using a byte-for-byte copy of the old world. The new copy uses port 25566 to avoid the active server. Two forced-load tickets were removed before graceful shutdown. The 26.4 instance was restarted and remains running in screen session `lumen-terrain-26.4-test` on `*:25566`.
- Original 26.3 files, configuration, world, and backup were not modified by the 26.4 test.

### Artifact identity

The requested successful run 48653098222 was downloaded and inspected. Its artifact JAR SHA-256 is `91d875745f2166fb90ce0ed8691095c92525d81f0f097bed1cb7aa369b3d5cf2`; its artifact ZIP SHA-256 is `3744cd7ffe5f471acac1873a7f832cce7fe464e57e05c757d25d07704a062b3b`. Neither equals the supplied `916de...` hash.

The supplied SHA-256 exactly matches the extracted JAR from later successful run 48654952402, artifact 16460810052. That JAR was installed to satisfy the supplied checksum. Its ZIP hash is `7d0c59b7a7f860ac203d640903261e7ccf88db7ed924ab734f1c91882f610807`. Comparing the two run JARs showed identical entry names and identical contents except for `native/windows-x86_64/LumenTerrainEngine.dll`; their Linux x86-64 native libraries are identical. The installed mod JAR hash is `916de1172a1f07e633d3d50f24a86439b63ea8fce64e0a1a36bfde54a8701f80`.

The selected JAR contains exactly the Windows x86-64, Linux x86-64, Linux ARM64, and macOS ARM64 native resources. Fabric Loader 0.20.1 was downloaded from Fabric Meta's 26.4 server-JAR endpoint; Fabric API 0.169.3+26.4 was downloaded from Fabric Maven and its embedded metadata declares Minecraft `~26.4-`.

### Live startup and operation

| Check | Result | Evidence |
|---|---|---|
| Minecraft/Fabric startup | PASS | Minecraft 26.4, Fabric Loader 0.20.1, 44 mods, server reached `Done` on port 25566 |
| Fabric API/mod compatibility | PASS | Fabric API 0.169.3+26.4 and Lumen Terrain 2.0.1 both listed by Fabric; no missing classes or dependency conflicts |
| Native extraction and JNI initialization | PASS | Linux x86-64 library extracted to `lte-native/linux-x86_64/2.0.1`, loaded by `System.load`, and native initialization/device-info/benchmark calls succeeded |
| OpenCL enumeration | PASS | Runtime reported Intel UHD Graphics 630 and one usable device |
| Actual OpenCL chunk dispatch | FAIL | First dispatch failed and the device was put into cooldown; no GPU dispatch completed |
| CPU fallback/analysis | PASS | Two forced-load regions in the copied world produced 50 observed generated chunks and 50 completed CPU surface analyses; 0 queue-full fallbacks |
| Client/gameplay test | NOT TESTED | No `~/.minecraft/versions` client, launcher, display session, or available player client was present |
| Original 26.3 preservation | PASS | Original server tree remained identical to its verified backup |

The complete first startup log showed no WARN/ERROR entries, exceptions, missing classes, or JNI linkage errors. Fabric logged `Mappings not present!` at INFO level while continuing normally. The telemetry at clean shutdown reported `generated-chunks-observed=50`, `surface-analyses=50`, `actual-gpu-dispatches=0`, `actual-cpu-analyses=50`, and `gpu-fallbacks=1`. Thus chunk observation and CPU diagnostics operated, but real GPU computation did not. The cause of the initial OpenCL dispatch failure is not established by the current generic log message.

### Confirmed scheduler recovery defect and local correction

Runtime evidence exposed a device cooldown routing defect: after `report(false)` marks a device unhealthy, `usableDeviceCount()` and `aggregateScore()` counted only `slot.usable`, while dispatch selection itself allows a device again after `retryAtNanos`. Since `HybridScheduler` gates new GPU assignment on `usableDeviceCount()`, the device could not receive the retry that would clear its unhealthy state. The second forced-load batch therefore remained CPU-only.

The local source now applies the same cooldown eligibility check to the schedulable-device count, aggregate score, device selection, and acquisition paths. A deterministic regression test verifies the device is unavailable before cooldown expiry and eligible after it. `./gradlew test --tests com.astryon.lte.gpu.DeviceSchedulerIndexTest` passed, and the complete `./gradlew test -x cleanNativeStaging --console=plain --no-daemon` suite passed: 32 tests, 0 failures, 0 errors, 0 skipped.

This correction is an uncommitted local source change and is **not** in the official JAR currently running in the 26.4 server. It has not been rebuilt into a release artifact, tested in-game, or validated by CI. It does not resolve the unknown reason for the original OpenCL dispatch failure.

The focused Gradle test invocation also ran its `cleanNativeStaging` dependency. The preserved source binary at `native/artifacts/linux-x86_64/LumenTerrainEngine.so` was not changed; the regenerated Linux staging/resource copies have the same SHA-256 (`19ce87df6f3d41447ea895a6e2d278c61cae6ffe825c471b7f0eec7d368616f4`). The complete suite was then run with `-x cleanNativeStaging`.

### Remaining live-runtime limitations

- Do not claim successful live GPU terrain processing, GPU recovery, or complete runtime compatibility yet. Investigate why the UHD 630 JNI/OpenCL dispatch returned failure, then validate retry behavior with a reviewed build.
- Do not claim player gameplay/client compatibility: no client connected. The test only exercised real server-side forced generation in the disposable copied world.
- The mod's Java/native log labels report native initialization as 2.0.1 but `getNativeVersion()` as 2.0.0. The native API currently identifies itself as 2.0.0; whether this is an intentional ABI version or stale diagnostic metadata needs clarification.
- No exact vanilla terrain parity was tested or claimed. The observer source reads chunk/heightmap data and computes detached diagnostic arrays; it contains no terrain commit path. This is source review, not a proof of parity.
- No source change was committed or pushed, and no GitHub Actions workflow was triggered for the local cooldown correction.

## Current version correction and GPU dispatch verification (2026-12-11)

### Version scope

The intended formal product version is **2.0.0** (short form **2.0**) for Minecraft 26.4. Earlier 2.0.1 references, successful run 48653098222, and the downloaded `916de...` artifact are retained as historical candidate records; they do not represent a separate intended release or approve the corrected current build. Active version metadata and current artifact names now use 2.0.0. The roadmap was not changed. No source was staged or committed, no push was made, and no GitHub Actions run was triggered.

### Root cause and fix

The failure was an argument-order mismatch at the JNI boundary, not an OpenCL driver/resource failure. `DeviceScheduler.DeviceProcessor` originally declared `(deviceIndex, x, z, heightmap)`, and `LTENative::gpuProcessTerrain` was used as a method reference. The native method's contract is `(x, z, deviceIndex, heightmap)`. Because the first three parameters are all `int`, Java accepted the method reference but mapped the arguments positionally: a chunk at `(1000, 1000)` reached JNI as device index `1000`, chunk `(0, 1000)`. JNI returned null for the invalid device index, and the scheduler correctly fell back to CPU. The same incorrect mapping was observed again on the cooldown re-probe for the next region.

`DeviceProcessor` now follows the native `(x, z, deviceIndex, heightmap)` order, so its production method reference matches the JNI contract. The new `dispatchPreservesCoordinatesAndNativeDeviceIndexOrder` regression test checks the chunk coordinates and selected native index. The earlier cooldown correction remains in place: schedulable-device count and aggregate score include a device once its retry deadline expires. Runtime logs confirmed the cooldown re-probe occurred; after the argument-order correction, GPU dispatch succeeded without fallback. Java, JNI, and native failure logs now preserve useful exception/dispatch details instead of reporting only a generic failure.

### Verification results

| Check | Result | Evidence |
|---|---|---|
| Gradle Java tests | PASS | `./gradlew test --console=plain --no-daemon -x cleanNativeStaging`; 33 tests, 0 failures, 0 errors, 0 skipped |
| Gradle build/JAR | PASS | Full `build` in an isolated project copy using the corrected sources and freshly built Linux native library |
| Python verifier unit tests | PASS | `python3 -m unittest discover -s tools/tests -v`; 6/6 |
| Native CMake build | PASS | Built in `/tmp/lte-26.4-gpu-20261211` without modifying `native/artifacts/` |
| Native CTest | PASS | 2/2 tests; `LTE_Test` exercised Intel UHD 630 OpenCL processing, CPU/GPU equivalence, resource ownership, invalid dispatches, and shutdown/reinitialization |
| Packaged JNI/OpenCL smoke test | PASS | Corrected 2.0.0 JAR loaded the Linux library, enumerated the UHD 630, benchmarked CPU/GPU, processed terrain data through JNI, and shut down successfully |
| Minecraft 26.4 live server | PASS | Corrected JAR loaded on the isolated server and completed actual GPU work (details below) |
| Strict four-platform JAR verification | BLOCKED | The local test JAR contains only Linux x86-64; verifier reports missing Windows x86-64, Linux ARM64, and macOS ARM64 native entries. No binaries were fabricated. |
| Corrected-source four-platform CI | NOT TESTED | No workflow was triggered; the prior run is historical evidence for the earlier candidate only. |
| Client gameplay/vanilla parity | NOT TESTED | No compatible client session was available; no exact terrain-parity claim is made. |

The test JAR SHA-256 is `5cdd5f50af51b552081e81cf074c179f997007c1e60f1af75bfc0dc3a24cb39a`. It contains the newly built Linux x86-64 library and is not the previous official multi-platform artifact. The CMake build emitted existing unused JNI-parameter and OpenCL deprecation warnings. The Java smoke test emitted the JDK 25 restricted-native-access warning for `System.load`; the load succeeded.

### Live Minecraft 26.4 result

The isolated installation is `/home/transporteverything/Lumen-Terrain-Test-Server-26.4`, port `25566`, using Minecraft 26.4, Fabric Loader 0.20.1, Fabric API 0.169.3+26.4, OpenJDK 25.0.5.1, and the local corrected Lumen Terrain 2.0.0 JAR. The OpenCL device was Intel UHD Graphics 630. The startup reached `Done`; Fabric listed LTE as 2.0.0, native loading/initialization succeeded, and the GPU was marked ready.

Two fresh regions in the copied world produced shutdown telemetry of **162 generated chunks observed, 162 surface analyses, 12 actual GPU dispatches, 150 CPU analyses, 0 GPU failures, 0 GPU fallbacks, and 0 queue-full fallbacks**. The first corrected run also recorded 12 CPU/GPU overlap tasks. The forced-load tickets were removed before clean shutdown. The original 26.3 server/world was not touched; its verified backup remains `/home/transporteverything/Lumen-Terrain-Test-Server-26.3-backup-20261210T223024Z`. The 2.0.1 candidate JAR and the first local pre-fix test JAR were moved to `.archived-mods/` inside the isolated 26.4 test installation, not deleted.

The corrected test server was restarted after verification and is currently running in screen session `lumen-terrain-26.4-test` on port 25566 with the corrected 2.0.0 JAR. The clean-shutdown verification log was preserved at `logs/lte-2.0.0-gpu-verification-20261211.log`. Forced generation produced two transient `Can't keep up` warnings while loading regions; startup also emitted the existing JOML `Unsafe` deprecation warning. No GPU dispatch error, JNI linkage error, missing class, dependency conflict, or crash occurred in the corrected run.

LTE remains a read-only diagnostic observer by source design: the fix changes only argument ordering and diagnostics, and the observer/native paths continue to operate on detached height snapshots/output buffers. This server test confirms generated-chunk observation and real GPU execution, not exact vanilla terrain parity. No compatible client connected, so player gameplay remains untested.

### Release assessment

The JNI/OpenCL dispatch issue is fixed and **GPU execution is verified on Linux x86-64 with Intel UHD Graphics 630**, including a real Minecraft 26.4 server workload. The corrected 2.0.0 build is **not release-approved**: current-source four-platform CI and a strict four-library JAR artifact are still required. Windows x86-64, Linux ARM64, and macOS ARM64 are not verified for this corrected source, and physical hardware beyond the named Linux server was not tested.

## Cross-platform candidate verification follow-up (2026-12-25)

### Repository and preservation check

The repository is on `main` at `8db1832257b82e1b134371b17c11724ba49a8bc8`, matching `origin/main` before publication. All candidate changes were unstaged; no staged changes existed. The unrelated untracked `PUBLICATION-REVIEW.md`, existing `native/artifacts/linux-x86_64/LumenTerrainEngine.so`, and Python bytecode caches were left out of the candidate and preserved.

The historical 26.4 verification log remains intact and records the 162 analyses, 12 successful GPU dispatches, 150 CPU analyses, and zero GPU failures/fallbacks. A fresh environment check found that the previously reported `lumen-terrain-26.4-test` screen session no longer exists and port 25566 is not listening. The isolated server is therefore **not currently running**; its installed 2.0.0 JAR and evidence log were not changed, and no attempt was made to restart it. The original 26.3 server, verified backup, and unrelated server were not accessed.

### Repeat local checks

- `./gradlew test --rerun-tasks --console=plain --no-daemon -x cleanNativeStaging` — **PASS**, 33 tests, 0 failures/errors/skips.
- `python3 -m unittest discover -s tools/tests -p 'test_*.py' -v` — **PASS**, 6/6.
- Fresh Release CMake build in `/tmp/lte-final-ci-20261225` and CTest — **PASS**, 2/2. `LTE_Test` again detected the Intel UHD Graphics 630, passed OpenCL processing and CPU/GPU equivalence with zero mismatches, and passed resource ownership and shutdown/reinitialization checks.
- A fresh isolated Gradle build bundled only the newly built Linux x86-64 library; the packaged JNI/OpenCL smoke test — **PASS**. Fabric metadata reports version 2.0.0, Minecraft `~26.4`, Loader minimum 0.20.1, Java minimum 25. The smoke test loaded JNI, enumerated the GPU, processed GPU work, handled invalid inputs, and shut down successfully.
- Strict four-platform verification of that local JAR remains **BLOCKED as expected**: only the locally available Linux x86-64 binary is present; Windows x86-64, Linux ARM64, and macOS ARM64 binaries are reserved for CI. No native binaries were synthesized.

The isolated local JAR is `/tmp/lte-final-package-20261225/project/build/libs/lumen-terrain-engine-2.0.0.jar`, SHA-256 `5cdd5f50af51b552081e81cf074c179f997007c1e60f1af75bfc0dc3a24cb39a`. It is a local test artifact, not the final universal candidate.

### CI and release state at follow-up

The four-platform matrix remains Windows x86-64, Linux x86-64, Linux ARM64, and macOS ARM64. The earlier successful Actions run belongs to the historical 2.0.1-labeled candidate and does not verify this corrected source. At this point no current-source commit, push, workflow run, or universal JAR artifact exists. Release approval remains **PENDING** until the current source passes each platform job and the assembly job's strict exact-four-library verifier and artifact upload. Physical client/gameplay testing and exact vanilla terrain parity also remain unverified.
