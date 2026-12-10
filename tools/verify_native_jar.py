#!/usr/bin/env python3
"""Check that a release JAR contains exactly LTE's four native platform files."""

from __future__ import annotations

import argparse
import sys
import zipfile
from collections import Counter
from pathlib import Path


EXPECTED_NATIVE_FILES = {
    "native/windows-x86_64/LumenTerrainEngine.dll",
    "native/linux-x86_64/libLumenTerrainEngine.so",
    "native/linux-arm64/libLumenTerrainEngine.so",
    "native/macos-arm64/libLumenTerrainEngine.dylib",
}


def validate_jar(jar_path: Path) -> list[str]:
    errors: list[str] = []
    try:
        with zipfile.ZipFile(jar_path) as jar:
            names = [info.filename for info in jar.infolist()]
            corrupt_entry = jar.testzip()
            for name in sorted(EXPECTED_NATIVE_FILES & set(names)):
                try:
                    if not jar.read(name):
                        errors.append(f"empty native entry: {name}")
                except KeyError as error:
                    errors.append(f"cannot read native entry {name}: {error}")
    except (OSError, zipfile.BadZipFile) as error:
        return [f"cannot read JAR {jar_path}: {error}"]

    if corrupt_entry is not None:
        errors.append(f"corrupt ZIP entry: {corrupt_entry}")

    counts = Counter(names)
    duplicates = sorted(
        name for name, count in counts.items()
        if count > 1 and name.startswith("native/") and not name.endswith("/")
    )
    if duplicates:
        errors.append("duplicate native entries: " + ", ".join(duplicates))

    actual = {
        name for name in names
        if name.startswith("native/") and not name.endswith("/")
    }
    missing = sorted(EXPECTED_NATIVE_FILES - actual)
    unexpected = sorted(actual - EXPECTED_NATIVE_FILES)
    if missing:
        errors.append("missing native entries: " + ", ".join(missing))
    if unexpected:
        errors.append("unexpected native entries: " + ", ".join(unexpected))

    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path, help="assembled mod JAR to verify")
    args = parser.parse_args()

    errors = validate_jar(args.jar)
    if errors:
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
        return 1

    print(f"Verified {args.jar}: exactly four supported native resources, no extras.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
