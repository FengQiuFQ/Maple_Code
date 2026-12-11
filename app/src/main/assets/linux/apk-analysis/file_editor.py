#!/usr/bin/python3
"""Workspace file inspection and exact, copy-on-write byte edits."""

import argparse
import hashlib
import json
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path


def integer(text):
    value = int(text, 0)
    if value < 0:
        raise argparse.ArgumentTypeError("expected a non-negative offset or length")
    return value


def new_output(path, writer):
    with path.open("xb") as output:
        try:
            writer(output)
        except BaseException:
            output.close()
            path.unlink()
            raise


def inspect(path):
    with path.open("rb") as source:
        magic = source.read(16)
        source.seek(0)
        digest = hashlib.file_digest(source, "sha256").hexdigest()
    kind = "binary"
    if magic.startswith(b"\x7fELF"):
        kind = "elf"
    elif magic.startswith((b"dex\n", b"cdex")):
        kind = "dex"
    elif magic.startswith(b"\x03\x00\x08\x00"):
        kind = "binary-xml"
    elif magic.startswith(b"\x02\x00\x0c\x00"):
        kind = "resource-table"
    elif zipfile.is_zipfile(path):
        with zipfile.ZipFile(path) as archive:
            kind = "apk" if "AndroidManifest.xml" in archive.namelist() else "zip"
    print(json.dumps({"path": str(path), "type": kind, "size": path.stat().st_size,
                      "sha256": digest, "magic": magic.hex()}, ensure_ascii=False))


def show_hex(path, offset, length):
    if length > 1024 * 1024:
        raise ValueError("hex output is limited to 1 MiB; select a smaller range")
    with path.open("rb") as source:
        source.seek(offset)
        data = source.read(length)
    for pos in range(0, len(data), 16):
        row = data[pos:pos + 16]
        printable = "".join(chr(b) if 32 <= b < 127 else "." for b in row)
        print(f"{offset + pos:08x}  {row.hex(' '):47}  |{printable}|")


def patch(path, offset, expected, replacement, target):
    before, after = bytes.fromhex(expected), bytes.fromhex(replacement)
    if not before or len(before) != len(after):
        raise ValueError("expected and replacement bytes must have the same non-zero length")
    with path.open("rb") as source:
        source.seek(offset)
        if source.read(len(before)) != before:
            raise ValueError("original bytes do not match at the requested offset")

        def write(output):
            source.seek(0)
            shutil.copyfileobj(source, output)
            output.seek(offset)
            output.write(after)

        new_output(target, write)
    inspect(target)


def archive(path, entry, target):
    with zipfile.ZipFile(path) as source:
        if entry is None:
            if target is not None:
                raise ValueError("--output requires --entry")
            for item in source.infolist():
                print(json.dumps({"name": item.filename, "size": item.file_size,
                                  "compressed": item.compress_size}, ensure_ascii=False))
            return
        if target is None:
            raise ValueError("--entry requires an explicit --output file")
        matches = [item for item in source.infolist() if item.filename == entry]
        if len(matches) != 1 or matches[0].is_dir():
            raise ValueError("entry must identify exactly one regular archive file")

        def write(output):
            with source.open(matches[0]) as data:
                shutil.copyfileobj(data, output)

        new_output(target, write)
    inspect(target)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("info", "hex", "patch", "zip", "elf"):
        command = commands.add_parser(name)
        command.add_argument("file", type=Path)
        if name in ("hex", "patch"):
            command.add_argument("--offset", type=integer, default=0)
        if name == "hex":
            command.add_argument("--length", type=integer, default=256)
        if name == "patch":
            command.add_argument("--expect", required=True)
            command.add_argument("--replace", required=True)
            command.add_argument("--output", type=Path, required=True)
        if name == "zip":
            command.add_argument("--entry")
            command.add_argument("--output", type=Path)
    args = parser.parse_args(argv)
    try:
        if args.command == "info":
            inspect(args.file)
        elif args.command == "hex":
            show_hex(args.file, args.offset, args.length)
        elif args.command == "patch":
            patch(args.file, args.offset, args.expect, args.replace, args.output)
        elif args.command == "zip":
            archive(args.file, args.entry, args.output)
        else:
            return subprocess.run(["readelf", "-W", "-h", "-l", "-S", "-d", "--", str(args.file)],
                                  check=False).returncode
    except (OSError, ValueError, KeyError, zipfile.BadZipFile, RuntimeError) as error:
        print(f"file_editor: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
