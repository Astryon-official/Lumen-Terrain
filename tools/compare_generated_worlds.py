#!/usr/bin/env python3
"""Compare Minecraft Anvil chunk NBT from vanilla and LTE generated worlds.

Usage: python3 tools/compare_generated_worlds.py VANILLA_WORLD LTE_WORLD

Only the per-chunk LastUpdate game-time field is ignored. Block sections,
heightmaps, biomes, structures, block entities, ticks, and entities are compared.
"""

from __future__ import annotations

import gzip
import struct
import sys
import zlib
from pathlib import Path


def read_string(data: memoryview, offset: int) -> tuple[str, int]:
    length = struct.unpack_from(">H", data, offset)[0]
    offset += 2
    return bytes(data[offset : offset + length]).decode("utf-8"), offset + length


def parse_nbt(payload: bytes):
    data = memoryview(payload)
    offset = 0

    def raw(length: int) -> bytes:
        nonlocal offset
        if length < 0 or offset + length > len(data):
            raise ValueError("Truncated NBT payload")
        value = bytes(data[offset : offset + length])
        offset += length
        return value

    def byte() -> int:
        return raw(1)[0]

    def int32() -> int:
        return struct.unpack(">i", raw(4))[0]

    def string() -> str:
        nonlocal offset
        value, offset = read_string(data, offset)
        return value

    def value(tag: int):
        if tag == 1:
            return struct.unpack(">b", raw(1))[0]
        if tag == 2:
            return struct.unpack(">h", raw(2))[0]
        if tag == 3:
            return int32()
        if tag == 4:
            return struct.unpack(">q", raw(8))[0]
        if tag == 5:
            return struct.unpack(">f", raw(4))[0]
        if tag == 6:
            return struct.unpack(">d", raw(8))[0]
        if tag == 7:
            return raw(int32())
        if tag == 8:
            return string()
        if tag == 9:
            element_tag = byte()
            return [value(element_tag) for _ in range(int32())]
        if tag == 10:
            compound = {}
            while True:
                child_tag = byte()
                if child_tag == 0:
                    return compound
                name = string()
                compound[name] = value(child_tag)
        if tag == 11:
            return [int32() for _ in range(int32())]
        if tag == 12:
            return [struct.unpack(">q", raw(8))[0] for _ in range(int32())]
        raise ValueError(f"Unsupported NBT tag type {tag}")

    root_tag = byte()
    _root_name = string()
    result = value(root_tag)
    if offset != len(data):
        raise ValueError(f"Trailing bytes in NBT payload ({offset}/{len(data)})")
    return result


def region_chunks(path: Path) -> dict[int, dict]:
    data = path.read_bytes()
    if len(data) < 8192:
        raise ValueError(f"Truncated region file: {path}")
    chunks = {}
    for slot in range(1024):
        location = struct.unpack_from(">I", data, slot * 4)[0]
        sector_offset, _sector_count = location >> 8, location & 0xFF
        if sector_offset == 0:
            continue
        start = sector_offset * 4096
        length = struct.unpack_from(">I", data, start)[0]
        compression = data[start + 4]
        payload = data[start + 5 : start + 4 + length]
        if compression & 0x80:
            raise ValueError(f"External chunk streams are unsupported: {path}, slot {slot}")
        if compression == 1:
            decoded = gzip.decompress(payload)
        elif compression == 2:
            decoded = zlib.decompress(payload)
        elif compression == 3:
            decoded = payload
        else:
            raise ValueError(f"Unknown compression type {compression} in {path}")
        chunks[slot] = parse_nbt(decoded)
    return chunks


def first_difference(left, right, path=""):
    if type(left) is not type(right):
        return path or "<root>"
    if isinstance(left, dict):
        if left.keys() != right.keys():
            return f"{path or '<root>'} keys"
        for key in sorted(left):
            if not path and key == "LastUpdate":
                continue
            diff = first_difference(left[key], right[key], f"{path}.{key}" if path else key)
            if diff:
                return diff
        return None
    if isinstance(left, list):
        if len(left) != len(right):
            return f"{path} length"
        for index, (a, b) in enumerate(zip(left, right)):
            diff = first_difference(a, b, f"{path}[{index}]")
            if diff:
                return diff
        return None
    return None if left == right else path


def dimensions(world: Path) -> dict[str, Path]:
    root = world / "dimensions"
    return {
        str(path.parent.relative_to(root)): path
        for path in root.rglob("region")
        if path.is_dir()
    }


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    vanilla, lte = map(lambda arg: Path(arg).resolve(), sys.argv[1:])
    vanilla_dims, lte_dims = dimensions(vanilla), dimensions(lte)
    if vanilla_dims.keys() != lte_dims.keys():
        print("Dimension sets differ:", vanilla_dims.keys() ^ lte_dims.keys())
        return 1

    compared = 0
    last_update_differences = 0
    for dimension in sorted(vanilla_dims):
        vanilla_regions = {p.name: p for p in vanilla_dims[dimension].glob("r.*.*.mca")}
        lte_regions = {p.name: p for p in lte_dims[dimension].glob("r.*.*.mca")}
        if vanilla_regions.keys() != lte_regions.keys():
            print(f"{dimension}: region file sets differ")
            return 1
        for region in sorted(vanilla_regions):
            vanilla_chunks = region_chunks(vanilla_regions[region])
            lte_chunks = region_chunks(lte_regions[region])
            if vanilla_chunks.keys() != lte_chunks.keys():
                print(f"{dimension}/{region}: chunk slot sets differ")
                return 1
            for slot in sorted(vanilla_chunks):
                a, b = vanilla_chunks[slot], lte_chunks[slot]
                compared += 1
                if a.get("LastUpdate") != b.get("LastUpdate"):
                    last_update_differences += 1
                diff = first_difference(a, b)
                if diff:
                    rx, rz = map(int, region[2:-4].split("."))
                    cx, cz = rx * 32 + slot % 32, rz * 32 + slot // 32
                    print(f"Mismatch at {dimension} chunk ({cx}, {cz}): {diff}")
                    return 1
    print(f"Compared {compared} generated chunks across {len(vanilla_dims)} dimension(s).")
    print("Chunk NBT matches except per-chunk LastUpdate game-time values.")
    print(f"Chunks with LastUpdate differences: {last_update_differences}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
