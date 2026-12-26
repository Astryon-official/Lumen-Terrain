# Lumen Terrain

**Hybrid CPU & GPU Terrain Analysis Engine for Minecraft**

![Version](https://img.shields.io/badge/Version-2.0.0-blue?style=flat-square)
![Minecraft](https://img.shields.io/badge/Minecraft-26.4-green?style=flat-square)
![Fabric](https://img.shields.io/badge/Mod_Loader-Fabric-dbb58a?style=flat-square)
![Java](https://img.shields.io/badge/Java-25-orange?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)
![Platforms](https://img.shields.io/badge/Platforms-4-purple?style=flat-square)

Developed by **[Astryon](https://github.com/Astryon-official)**.

[Download](https://github.com/Astryon-official/Lumen-Terrain/releases) · [Report an Issue](https://github.com/Astryon-official/Lumen-Terrain/issues) · [Build Verification](https://github.com/Astryon-official/Lumen-Terrain/actions)

---

## Overview

Lumen Terrain Engine (LTE) is an open-source, server-side Minecraft mod that introduces a hybrid CPU and GPU computing architecture for terrain observation and analysis.

Built using Java, C++, JNI and OpenCL, Lumen Terrain distributes diagnostic workloads across available processing hardware through a dedicated hybrid scheduling system.

Lumen Terrain 2.0 establishes the technical foundation for future terrain computing, advanced hardware integration and intelligent workload scheduling.

The current implementation operates as a read-only observer of generated Minecraft terrain. It does not replace or modify Minecraft's terrain generation pipeline, and it does not currently claim to accelerate vanilla chunk generation.

## Features

### Hybrid CPU & GPU Computing

- Dedicated CPU and GPU worker pools.
- GPU-preferred hybrid workload scheduling.
- Automatic hardware detection.
- Concurrent CPU and GPU diagnostic processing.
- Automatic CPU fallback when GPU execution is unavailable.
- GPU device failure recovery and cooldown-based re-probing.
- Bounded task queues and controlled worker lifecycle management.

### Native Computing Engine

- Native C++20 computing engine.
- Java Native Interface integration.
- OpenCL-compatible GPU processing.
- Native CPU diagnostic processing.
- Deterministic integer-based terrain diagnostics.
- Automatic platform detection and native library loading.
- Universal cross-platform JAR packaging.

### Hardware Intelligence

- CPU and GPU hardware profiling.
- Automatic backend benchmarking.
- Cached hardware profiles.
- GPU device capability detection.
- Hybrid runtime workload routing.
- Device health and recovery management.

### Minecraft Integration

- Minecraft 26.4 compatibility.
- Fabric-based server integration.
- Generated-chunk observation.
- Read-only terrain height analysis.
- Immutable diagnostic result handling.
- Server lifecycle integration.
- CPU and GPU workload statistics.
- GPU failure and fallback telemetry.

## Download

Download Lumen Terrain from the official GitHub Releases page.

**[Download Lumen Terrain](https://github.com/Astryon-official/Lumen-Terrain/releases)**

The universal distribution contains all four supported native platform libraries in a single JAR.

Current version:

| Component | Version |
|---|---|
| Lumen Terrain | 2.0.0 |
| Minecraft | 26.4 |
| Fabric Loader | 0.20.1 minimum |
| Fabric API | 0.169.3+26.4 |
| Java | 25 |

Universal artifact:

`lumen-terrain-engine-2.0.0.jar`

Individual native libraries do not need to be downloaded separately.

## Supported Platforms

Lumen Terrain supports the following native operating system and architecture combinations.

| Operating System | Architecture | Automated Build & Testing |
|---|---|---|
| Windows | x86-64 | Passed |
| Linux | x86-64 | Passed |
| Linux | ARM64 | Passed |
| macOS | ARM64 (Apple Silicon) | Passed |

### Currently Unsupported Platforms

- Windows ARM64.
- macOS x86-64 (Intel).
- 32-bit operating systems.

Automated platform verification does not establish physical GPU compatibility on every supported platform.

## System Requirements

### Required

- Minecraft Java Edition 26.4 server.
- Fabric Loader 0.20.1 or later.
- Compatible Fabric API for Minecraft 26.4.
- Java 25.
- A supported operating system and CPU architecture.

### Optional GPU Requirements

- An OpenCL-compatible GPU.
- Compatible GPU drivers.
- A functioning OpenCL runtime.

A GPU is not required to run Lumen Terrain. CPU diagnostic processing remains available when GPU execution is unavailable.

Java 25 is the verified runtime. Later Java versions have not been independently validated.

## Installation

1. Install a Fabric Minecraft 26.4 server.
2. Install the compatible Fabric API.
3. Download the Lumen Terrain universal JAR.
4. Place `lumen-terrain-engine-2.0.0.jar` into the server's `mods` directory.
5. Start the Minecraft server.
6. Review the server console for Lumen Terrain initialization and hardware detection messages.

Example server directory:

```text
minecraft-server/
├── config/
├── mods/
│   ├── fabric-api.jar
│   └── lumen-terrain-engine-2.0.0.jar
├── world/
├── server.properties
└── fabric-server-launch.jar
```

Lumen Terrain is a server-side mod. It does not implement client rendering or require a client-side terrain rendering component.

## Configuration

Lumen Terrain provides configurable diagnostic processing through its configuration file:

```text
config/lte.properties
```

The engine supports CPU processing and GPU-preferred hybrid processing.

When GPU processing is configured and a compatible device is available, Lumen Terrain can initialize both CPU and GPU workers.

Example startup output:

```text
[LTE] Native core initialized (v2.0.0)
[LTE] Native version: 2.0.0
[LTE] GPU runtime available: true
[LTE] GPU ready: Intel(R) UHD Graphics 630
[LTE] Usable GPU devices: 1
[LTE] Hybrid worker pool started: CPU workers=1, GPU workers=1
```

Actual CPU and GPU workload distribution is reported through Lumen Terrain's runtime statistics.

GPU initialization alone does not establish successful GPU dispatch.

## Engine Architecture

Lumen Terrain uses a modular hybrid computing architecture.

```mermaid
flowchart TD
    A[Minecraft Server] --> B[Generated Chunk Observer]
    B --> C[Immutable Terrain Snapshot]
    C --> D[Bounded Task Queue]
    D --> E[Hybrid Device Scheduler]
    E --> F[CPU Worker Pool]
    E --> G[GPU Worker Pool]
    F --> H[CPU Terrain Diagnostics]
    G --> I[JNI Native Interface]
    I --> J[OpenCL GPU Backend]
    J --> K[Diagnostic Results]
    H --> K
    K --> L[Runtime Statistics]
    J -. GPU Failure .-> M[CPU Fallback]
    M --> H
```

### CPU Processing

The CPU backend provides terrain diagnostic processing independently of GPU availability.

CPU workers can process scheduled diagnostic workloads and provide fallback processing when GPU execution fails.

### GPU Processing

The GPU backend uses OpenCL through the native computing engine.

Compatible GPU devices are detected, initialized and made available to the hybrid scheduler.

GPU processing is used for supported diagnostic workloads. Successful dispatches and device failures are tracked through runtime telemetry.

### Hybrid Scheduling

The hybrid scheduler manages workload distribution between CPU and GPU workers.

Its responsibilities include:

- Device selection.
- Workload routing.
- Device availability tracking.
- Failure recovery.
- Cooldown management.
- CPU fallback.
- Worker lifecycle management.

The configured processing policy determines runtime routing. Hardware benchmark scores and legacy backend preferences do not independently establish actual workload distribution.

### Native Platform Layer

The native platform layer detects the operating system and architecture, selects the appropriate packaged native library, and loads it through JNI.

The universal JAR contains native binaries for all four supported platforms.

## Engineering Verification

Lumen Terrain 2.0.0 has completed automated cross-platform build, test and packaging verification.

### Automated Test Results

| Verification | Result |
|---|---|
| Java test executions across four platforms | 132/132 passed |
| Native CI test executions | 7/7 passed |
| Python verification tests | 6/6 passed |
| Native CPU/OpenCL equivalence | Passed locally |
| Packaged JNI smoke test | Passed locally |
| Universal JAR assembly | Passed |
| Strict native packaging verification | Passed |

### Cross-Platform CI

| Platform | Java Tests | Native CTest |
|---|---:|---:|
| Windows x86-64 | 33/33 | 1/1 |
| Linux x86-64 | 33/33 | 2/2 |
| Linux ARM64 | 33/33 | 2/2 |
| macOS ARM64 | 33/33 | 2/2 |

### Physical GPU Verification

Lumen Terrain 2.0.0 was tested on an isolated Minecraft 26.4 server using Intel UHD Graphics 630 under Linux.

| Runtime Metric | Result |
|---|---:|
| Total terrain analyses | 162 |
| CPU analyses | 150 |
| Successful GPU dispatches | 12 |
| GPU failures | 0 |
| GPU fallbacks | 0 |

These results demonstrate successful CPU and GPU diagnostic execution on the tested hardware.

They do not represent Minecraft chunk generation performance or a general performance benchmark.

### Verified Build

Source revision:

```text
f6945bde6accb1e28c2b4ce6b7495c89695c5a32
```

GitHub Actions run:

[Run 51759727287](https://github.com/Astryon-official/Lumen-Terrain/actions/runs/51759727287)

Universal JAR SHA-256:

```text
30afc34e2687c92a874e2f4a4916bf6060c54a4b557dacdf70c0f9206ae3750a
```

The checksum applies to the extracted JAR, not the downloaded GitHub Actions ZIP archive.

## Current Limitations

Lumen Terrain remains under active development.

The following limitations apply to version 2.0.0:

- Physical GPU verification has been completed on Intel UHD Graphics 630 under Linux.
- Additional physical GPU validation remains outstanding on Windows, Linux ARM64 and macOS.
- Dedicated GPU compatibility requires further physical hardware testing.
- Comprehensive client gameplay testing remains outstanding.
- Exact vanilla terrain parity has not been independently established.
- Later Java runtime versions have not been verified.
- Minecraft versions other than the declared target are not guaranteed to work.
- Current terrain processing is diagnostic and read-only.
- Accelerated vanilla chunk generation is not currently implemented or claimed.

Hosted GitHub Actions runners do not provide comprehensive physical GPU testing. Successful compilation and automated testing must not be interpreted as proof of GPU compatibility on every device.

Detailed verification evidence, historical investigations and outstanding engineering requirements are documented in:

- [Engineering Audit](ENGINEERING-AUDIT.md)
- [Engineering Verification Report](ENGINEERING-VERIFICATION-REPORT.md)

## Development

### Development Requirements

- Java Development Kit 25.
- CMake 3.20 or later.
- A C++20-compatible compiler.
- Java 25 JNI headers.
- Git.
- Python 3.
- Platform-specific native build tools.

The repository includes vendored Khronos OpenCL headers.

### Clone the Repository

```bash
git clone https://github.com/Astryon-official/Lumen-Terrain.git
cd Lumen-Terrain
```

### Java Build

Linux and macOS:

```bash
./gradlew build
```

Windows:

```powershell
.\gradlew.bat build
```

### Java Tests

Linux and macOS:

```bash
./gradlew test
```

Windows:

```powershell
.\gradlew.bat test
```

### Native Build

```bash
cmake -S native -B native/build -DCMAKE_BUILD_TYPE=Release
cmake --build native/build --config Release
```

### Native Tests

```bash
ctest --test-dir native/build --build-config Release --output-on-failure
```

Run the `LTE_Test` native test executable separately when an OpenCL runtime is installed.

The native test harness checks CPU/OpenCL equivalence on enumerated devices and completes CPU checks when no compatible GPU device is available.

### Linux Native Dependencies

Linux native builds require the OpenCL ICD loader development package.

For Ubuntu and Debian-based distributions:

```bash
sudo apt install build-essential cmake ocl-icd-opencl-dev
```

A compatible vendor OpenCL runtime is required for actual GPU execution.

### Windows Native Dependencies

Windows x86-64 builds require the Visual Studio x64 C++ toolchain, including:

- `cl.exe`
- `lib.exe`
- CMake

CMake generates a 64-bit OpenCL import library from the vendored definition file:

```text
native/third_party/opencl.def
```

A separate OpenCL SDK is not required to compile the native engine.

Actual GPU execution requires the standard `OpenCL.dll` loader and compatible vendor GPU drivers.

### macOS Native Dependencies

macOS ARM64 builds require:

- Apple Silicon hardware or a compatible ARM64 build environment.
- Xcode Command Line Tools.
- CMake.
- Java 25 JNI headers.

The native engine links against the system OpenCL framework.

### Native Access

Java 25 may emit a restricted-native-access warning when Lumen Terrain loads its native library through `System.load`.

The verified Java 25 JNI smoke test completed successfully despite this warning.

Later Java versions may require explicit native-access configuration.

## Universal JAR Packaging

Lumen Terrain's GitHub Actions workflow builds and tests native components across all four supported platforms.

Each platform job:

1. Compiles the native engine.
2. Executes the configured native tests.
3. Executes the Java test suite.
4. Uploads its native library.
5. Uploads its test reports.

A dependent packaging job assembles the universal JAR and performs strict native artifact verification.

The packaging verifier ensures that the JAR contains exactly the four expected native platform paths, without missing, duplicate or unsupported native libraries.

A failed platform build, test or packaging check prevents the final universal artifact from being uploaded.

Native artifacts are staged under:

```text
native/artifacts/<platform>/
```

Gradle clears previously generated native staging output before collecting artifacts, preventing stale native binaries from leaking into subsequent builds.

A local JAR built without staged native artifacts remains capable of Java CPU diagnostic processing.

### Downloading CI Artifacts

After a successful GitHub Actions run, download:

```text
lumen-terrain-engine-cross-platform
```

from the workflow's **Artifacts** section.

Individual native builds and test reports are also available separately:

```text
native-<platform-id>
test-reports-<platform-id>
```

### Verifying a Downloaded JAR

```bash
python3 tools/verify_native_jar.py lumen-terrain-engine-2.0.0.jar
```

### Verifying the SHA-256 Checksum

Linux:

```bash
sha256sum lumen-terrain-engine-2.0.0.jar
```

macOS:

```bash
shasum -a 256 lumen-terrain-engine-2.0.0.jar
```

Windows PowerShell:

```powershell
Get-FileHash .\lumen-terrain-engine-2.0.0.jar -Algorithm SHA256
```

Compare the resulting checksum with the checksum published for the corresponding verified artifact.

## Project Structure

```text
Lumen-Terrain/
├── .github/
│   └── workflows/
├── native/
├── src/
│   ├── main/
│   └── test/
├── tools/
├── ENGINEERING-AUDIT.md
├── ENGINEERING-VERIFICATION-REPORT.md
├── README.md
└── LICENSE
```

### Java Architecture

```text
com.astryon.lte
├── chunk/       Task lifecycle and bounded queues
├── terrain/     Terrain snapshots and CPU diagnostics
├── generation/  Hybrid routing and fallback
├── gpu/         JNI integration and device scheduling
├── platform/    Native platform detection and loading
├── benchmark/   Hardware benchmarking and profiling
├── events/      Chunk observation and server lifecycle
└── monitor/     Workload and runtime statistics
```

## Roadmap

Lumen Terrain 2.0 establishes the foundation for future development of the Lumen Terrain Engine.

Planned areas of development include:

- Advanced VRAM integration.
- Advanced DRAM integration.
- Additional platform support.
- Machine learning integration.
- Predictive generation research.
- Intelligent terrain workload scheduling.
- Expanded hardware compatibility.
- Improved diagnostic and performance telemetry.

Future functionality remains subject to engineering research, implementation and verification.

Planned features should not be interpreted as functionality already available in the current release.

## Contributing

Contributions, bug reports and technical feedback are welcome.

When reporting an issue, include:

- Lumen Terrain version.
- Minecraft version.
- Fabric Loader and Fabric API versions.
- Operating system and architecture.
- Java version.
- CPU and GPU models.
- GPU driver and OpenCL runtime information, where applicable.
- Relevant server logs.
- Steps to reproduce the issue.

Remove private information, credentials and authentication tokens from logs before submitting them.

For development contributions:

- Preserve existing platform compatibility.
- Include regression tests for bug fixes.
- Maintain accurate engineering documentation.
- Do not introduce unsupported performance claims.
- Ensure changes pass the relevant automated verification checks.

[Report an Issue](https://github.com/Astryon-official/Lumen-Terrain/issues)

## License

Lumen Terrain is open-source software licensed under the MIT License.

See [LICENSE](LICENSE) for the full license terms.

---

## Astryon

Lumen Terrain is developed by **Astryon**, an independent software development organisation.

[GitHub Organisation](https://github.com/Astryon-official) · [Lumen Terrain Repository](https://github.com/Astryon-official/Lumen-Terrain)

**Lumen Terrain Engine — Building the foundation for intelligent terrain computing.**
