#!/usr/bin/env python3
"""Verify 16 KB ELF LOAD & GNU_RELRO alignment for arm64-v8a libraries inside an APK."""
from __future__ import annotations

import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

PAGE_SIZE_16K = 0x4000


def find_readelf() -> str:
    for tool in ("llvm-readelf", "readelf"):
        path = shutil.which(tool)
        if path:
            return path
    raise FileNotFoundError("Neither llvm-readelf nor readelf found in PATH")


def inspect_apk(apk_path: Path, strict_relro: bool = False) -> int:
    if not apk_path.is_file():
        print(f"ERROR: APK not found: {apk_path}", file=sys.stderr)
        return 2
    readelf = find_readelf()
    load_failures: list[str] = []
    relro_warnings: list[str] = []

    with tempfile.TemporaryDirectory(prefix="check16k-") as td:
        with zipfile.ZipFile(apk_path) as zf:
            sos = sorted(
                n for n in zf.namelist()
                if n.startswith("lib/arm64-v8a/") and n.endswith(".so")
            )
            if not sos:
                print(f"INFO: No arm64-v8a .so files in {apk_path}")
                return 0
            for name in sos:
                info = zf.getinfo(name)
                if info.compress_type != zipfile.ZIP_STORED:
                    load_failures.append(f"{name}: compressed (must be STORED for 16 KB mmap)")
                out_file = Path(td) / Path(name).name
                out_file.write_bytes(zf.read(name))
                proc = subprocess.run(
                    [readelf, "-lW", str(out_file)],
                    check=True,
                    capture_output=True,
                    text=True,
                )
                for line in proc.stdout.splitlines():
                    stripped = line.strip()
                    if stripped.startswith("LOAD"):
                        align = int(stripped.split()[-1], 16)
                        if align < PAGE_SIZE_16K:
                            load_failures.append(f"{name}: LOAD align {hex(align)} < 0x4000")
                            break
                    elif stripped.startswith("GNU_RELRO"):
                        parts = stripped.split()
                        end = int(parts[2], 16) + int(parts[5], 16)
                        if end % PAGE_SIZE_16K != 0:
                            relro_warnings.append(
                                f"{name}: GNU_RELRO end {hex(end)} (rem {hex(end % PAGE_SIZE_16K)})"
                            )

    print(f"Checked {len(sos)} arm64-v8a libraries in {apk_path.name}")
    if relro_warnings:
        print(f"RELRO advisories ({len(relro_warnings)}):")
        for msg in relro_warnings:
            print(f"  WARN {msg}")
    if load_failures:
        print(f"16 KB LOAD/packaging failures ({len(load_failures)}):")
        for msg in load_failures:
            print(f"  FAIL {msg}")
        return 1
    if strict_relro and relro_warnings:
        return 1
    print("OK: All arm64-v8a LOAD segments are >= 16 KB aligned and STORED.")
    return 0


def main(argv: list[str]) -> int:
    strict = "--strict-relro" in argv
    args = [a for a in argv if a != "--strict-relro"]
    if not args:
        print("Usage: check-16kb-alignment.py [--strict-relro] <path/to/app.apk>")
        return 2
    return inspect_apk(Path(args[0]), strict_relro=strict)


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
