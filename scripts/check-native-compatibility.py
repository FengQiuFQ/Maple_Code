#!/usr/bin/env python3
"""Check bundled ELF imports against the NDK stubs for an Android API, without building."""

import argparse
import pathlib
import re
import subprocess
import sys


def dynamic_symbols(readelf, binary, *, undefined):
    output = subprocess.check_output([str(readelf), "--dyn-syms", "--wide", str(binary)], text=True)
    symbols = set()
    for line in output.splitlines():
        columns = line.split()
        if len(columns) < 8 or not columns[0].rstrip(":").isdigit():
            continue
        if (columns[6] == "UND") != undefined:
            continue
        if undefined and columns[4] != "GLOBAL":
            continue
        symbols.add(columns[7].replace("@@", "@"))
    return symbols


def check(ndk, api, directory):
    host = "windows-x86_64" if sys.platform == "win32" else "darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64"
    toolchain = ndk / "toolchains/llvm/prebuilt" / host
    readelf = toolchain / "bin" / ("llvm-readelf.exe" if sys.platform == "win32" else "llvm-readelf")
    stubs = toolchain / "sysroot/usr/lib/aarch64-linux-android" / str(api)
    if not readelf.is_file() or not stubs.is_dir():
        raise ValueError(f"NDK tools or API {api} stubs missing: {ndk}")
    binaries = sorted(directory.glob("*.so"))
    if not binaries:
        raise ValueError(f"No native binaries: {directory}")
    for binary in binaries:
        header = binary.read_bytes()[:20]
        if header[:6] != b"\x7fELF\x02\x01" or int.from_bytes(header[18:20], "little") != 183:
            raise ValueError(f"Expected ARM64 ELF: {binary.name}")
        dynamic = subprocess.check_output([str(readelf), "--dynamic", str(binary)], text=True)
        needed = re.findall(r"Shared library: \[(.+?)\]", dynamic)
        exports = set()
        for library in needed:
            stub = stubs / library
            if not stub.is_file():
                raise ValueError(f"{binary.name}: system library missing on API {api}: {library}")
            exports.update(dynamic_symbols(readelf, stub, undefined=False))
        required = dynamic_symbols(readelf, binary, undefined=True)
        missing = required - exports
        if missing:
            raise ValueError(f"{binary.name}: API {api} imports missing: {', '.join(sorted(missing))}")
        print(f"{binary.name}: {len(required)} required imports available on API {api}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", required=True, type=pathlib.Path)
    parser.add_argument("--api", default=33, type=int)
    parser.add_argument("--directory", type=pathlib.Path,
                        default=pathlib.Path(__file__).resolve().parents[1] / "app/src/main/jniLibs/arm64-v8a")
    arguments = parser.parse_args()
    try:
        check(arguments.ndk, arguments.api, arguments.directory)
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
