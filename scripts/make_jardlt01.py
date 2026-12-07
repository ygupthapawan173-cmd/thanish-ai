#!/usr/bin/env python3
"""Generate a byte-verified JARDLT01 delta from two signed, monolithic APKs.

Usage: python3 scripts/make_jardlt01.py BASE.apk TARGET.apk OUTPUT.jdp.gz
Returns success without a delta if the full APK is smaller. Signing and release
publication remain the responsibility of the existing protected workflow.
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import mmap
import os
from pathlib import Path
import struct
import tempfile
import zipfile

LIMIT = 512 * 1024 * 1024
BLOCK = 64 * 1024
MAX_COMMANDS = 1_000_000
MAGIC = b"JARDLT01"


def check(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


def ranges(path: Path, data: mmap.mmap) -> dict[str, tuple[int, int]]:
    result = {}
    with zipfile.ZipFile(path) as archive:
        for entry in archive.infolist():
            at = entry.header_offset
            check(0 <= at <= len(data) - 30 and data[at:at + 4] == b"PK\x03\x04", "Invalid ZIP local header")
            name_len, extra_len = struct.unpack_from("<HH", data, at + 26)
            start = at + 30 + name_len + extra_len
            end = start + entry.compress_size
            check(0 <= start <= end <= len(data), "ZIP member outside APK")
            check(entry.filename not in result, "Duplicate ZIP member")
            result[entry.filename] = (start, end)
    return result


def chunks(data: mmap.mmap, start: int, end: int):
    while start < end:
        next_at = min(end, start + BLOCK)
        yield data[start:next_at]
        start = next_at


def exact(stream, n: int) -> bytes:
    result = stream.read(n)
    check(len(result) == n, "Truncated delta")
    return result


def verify(patch: Path, old: mmap.mmap, new: mmap.mmap) -> None:
    with gzip.open(patch, "rb") as delta:
        check(exact(delta, 8) == MAGIC, "Invalid magic")
        check(struct.unpack(">Q", exact(delta, 8))[0] == len(new), "Invalid target length")
        cursor = commands = 0
        while True:
            op = exact(delta, 1)
            if op == b"\x00":
                check(cursor == len(new) and not delta.read(1), "Incomplete or trailing delta")
                return
            commands += 1
            check(commands <= MAX_COMMANDS and op in (b"\x01", b"\x02"), "Invalid command")
            offset = struct.unpack(">Q", exact(delta, 8))[0] if op == b"\x01" else 0
            count = struct.unpack(">Q", exact(delta, 8))[0]
            check(0 < count <= len(new) - cursor, "Output out of bounds")
            if op == b"\x01":
                check(offset + count <= len(old), "Copy out of bounds")
            while count:
                n = min(count, BLOCK)
                data = old[offset:offset+n] if op == b"\x01" else exact(delta, n)
                check(data == new[cursor:cursor+n], "Reconstruction mismatch")
                offset += n
                cursor += n
                count -= n


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(BLOCK), b""):
            digest.update(block)
    return digest.hexdigest()


def generate(base: Path, target: Path, output: Path) -> bool:
    checksum = output.with_name(output.name + ".sha256")
    check(output.name.endswith(".jdp.gz"), "Expected .jdp.gz output")
    paths = [p.resolve() for p in (base, target, output, checksum)]
    check(len(set(paths)) == 4, "Input/output collision")
    check(not output.exists() and not checksum.exists() and not output.is_symlink() and not checksum.is_symlink(), "Output already exists")
    for p in (base, target):
        check(p.is_file() and 0 < p.stat().st_size <= LIMIT, "APK size outside supported bound")
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="jardlt-", dir=output.parent) as directory:
        temp = Path(directory) / "delta.gz"
        with base.open("rb") as bf, target.open("rb") as tf:
            with mmap.mmap(bf.fileno(), 0, access=mmap.ACCESS_READ) as old, mmap.mmap(tf.fileno(), 0, access=mmap.ACCESS_READ) as new:
                old_entries, new_entries = ranges(base, old), ranges(target, new)
                copies = []
                for name, (start, end) in new_entries.items():
                    if name not in old_entries or start == end:
                        continue
                    a, b = old_entries[name]
                    if end - start == b - a and all(x == y for x, y in zip(chunks(old, a, b), chunks(new, start, end))):
                        copies.append((start, end, a))
                check(len(copies) * 2 + 1 <= MAX_COMMANDS, "Too many delta commands")
                with temp.open("wb") as raw:
                    with gzip.GzipFile(filename="", fileobj=raw, mode="wb", compresslevel=6, mtime=0) as out:
                        out.write(MAGIC + struct.pack(">Q", len(new)))
                        cursor = 0
                        def literal(start: int, end: int) -> None:
                            if start < end:
                                out.write(b"\x02" + struct.pack(">Q", end - start))
                                for block in chunks(new, start, end):
                                    out.write(block)
                        for start, end, offset in sorted(copies):
                            check(cursor <= start < end, "Overlapping ZIP members")
                            literal(cursor, start)
                            out.write(b"\x01" + struct.pack(">QQ", offset, end - start))
                            cursor = end
                        literal(cursor, len(new))
                        out.write(b"\x00")
                verify(temp, old, new)
                if temp.stat().st_size >= len(new):
                    print("Delta omitted: no download saving")
                    return False
        temp_hash = Path(directory) / "checksum"
        temp_hash.write_text(f"{sha256(temp)}  {output.name}\n", encoding="ascii")
        # Hard-link publication is exclusive: never overwrite an existing release artifact.
        os.link(temp, output)
        try:
            os.link(temp_hash, checksum)
        except BaseException:
            output.unlink()
            raise
    print(f"Verified delta: {output.stat().st_size} bytes of {target.stat().st_size}")
    return True


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base", type=Path)
    parser.add_argument("target", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    try:
        generate(args.base, args.target, args.output)
    except (OSError, ValueError, zipfile.BadZipFile) as error:
        parser.exit(1, f"Delta generation failed: {error}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
