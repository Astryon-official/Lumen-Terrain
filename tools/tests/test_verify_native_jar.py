import sys
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from verify_native_jar import EXPECTED_NATIVE_FILES, validate_jar


class VerifyNativeJarTests(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.jar_path = Path(self.temp_dir.name) / "test.jar"

    def tearDown(self):
        self.temp_dir.cleanup()

    def write_jar(self, entries):
        with zipfile.ZipFile(self.jar_path, "w") as jar:
            for name, content in entries:
                jar.writestr(name, content)

    def test_accepts_exact_four_nonempty_platform_libraries(self):
        self.write_jar((name, b"native-library") for name in EXPECTED_NATIVE_FILES)
        self.assertEqual([], validate_jar(self.jar_path))

    def test_rejects_missing_platform_library(self):
        entries = [
            (name, b"native-library")
            for name in EXPECTED_NATIVE_FILES
            if "linux-arm64" not in name
        ]
        self.write_jar(entries)
        errors = validate_jar(self.jar_path)
        self.assertTrue(any("missing native entries" in error for error in errors))

    def test_rejects_unplanned_platform_or_extra_native_file(self):
        entries = [(name, b"native-library") for name in EXPECTED_NATIVE_FILES]
        entries.append(("native/windows-arm64/LumenTerrainEngine.dll", b"extra"))
        self.write_jar(entries)
        errors = validate_jar(self.jar_path)
        self.assertTrue(any("unexpected native entries" in error for error in errors))

    def test_rejects_incorrect_architecture_resource_mapping(self):
        entries = [
            (name, b"native-library")
            for name in EXPECTED_NATIVE_FILES
            if "linux-arm64" not in name
        ]
        entries.append(("native/linux-aarch64/libLumenTerrainEngine.so", b"native-library"))
        self.write_jar(entries)
        errors = validate_jar(self.jar_path)
        self.assertTrue(any("missing native entries" in error for error in errors))
        self.assertTrue(any("unexpected native entries" in error for error in errors))

    def test_rejects_empty_native_file(self):
        entries = [(name, b"native-library") for name in EXPECTED_NATIVE_FILES]
        entries[0] = (entries[0][0], b"")
        self.write_jar(entries)
        errors = validate_jar(self.jar_path)
        self.assertTrue(any("empty native entry" in error for error in errors))

    def test_rejects_duplicate_native_path(self):
        entries = [(name, b"native-library") for name in EXPECTED_NATIVE_FILES]
        duplicate = entries[0][0]
        entries.append((duplicate, b"second copy"))
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            self.write_jar(entries)
        errors = validate_jar(self.jar_path)
        self.assertTrue(any("duplicate native entries" in error for error in errors))


if __name__ == "__main__":
    unittest.main()
