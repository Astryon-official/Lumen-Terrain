package com.astryon.lte.platform;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class PlatformTest {

    @Test
    void resolvesSupportedNativeLibraryResources() {
        assertPlatform("Windows 11", "amd64", "windows-x86_64",
                "native/windows-x86_64/LumenTerrainEngine.dll");
        assertPlatform("Linux", "x86_64", "linux-x86_64",
                "native/linux-x86_64/libLumenTerrainEngine.so");
        assertPlatform("Linux", "aarch64", "linux-arm64",
                "native/linux-arm64/libLumenTerrainEngine.so");
        assertPlatform("Mac OS X", "arm64", "macos-arm64",
                "native/macos-arm64/libLumenTerrainEngine.dylib");
    }

    @Test
    void rejectsUnplannedOperatingSystemArchitectures() {
        Platform windowsArm = Platform.fromSystemProperties("Windows", "arm64");
        Platform macX64 = Platform.fromSystemProperties("Mac OS X", "x86_64");
        Platform unknown = Platform.fromSystemProperties("Plan9", "mips");

        assertFalse(windowsArm.isSupported());
        assertFalse(macX64.isSupported());
        assertFalse(unknown.isSupported());
        assertNull(unknown.nativeResourcePath());
    }

    @Test
    void missingNativeResourceIsReportedAsUnavailableWithoutCreatingFiles() {
        Platform linuxArm64 = Platform.fromSystemProperties("Linux", "aarch64");
        String version = "missing-test-" + UUID.randomUUID();
        var extractionDirectory = NativeLibraryExtractor.targetDirectory(
                linuxArm64, version);

        String extracted = NativeLibraryExtractor.extract(
                linuxArm64,
                linuxArm64.nativeResourcePath(),
                linuxArm64.libraryFileName(),
                version,
                new ClassLoader(null) { });

        assertNull(extracted, "an absent bundled library must select CPU fallback");
        assertFalse(Files.exists(extractionDirectory),
                "a missing resource must not leave a partial extraction directory");
    }

    private static void assertPlatform(
            String os,
            String arch,
            String expectedId,
            String expectedResource) {
        Platform platform = Platform.fromSystemProperties(os, arch);
        assertTrue(platform.isSupported());
        assertEquals(expectedId, platform.identifier());
        assertEquals(expectedResource, platform.nativeResourcePath());
    }
}
