#!/usr/bin/python3
"""Capstone CLI for distributions without a native cstool package."""

import argparse
import sys


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--version", action="store_true")
    parser.add_argument("arch", nargs="?", choices=("arm", "armbe", "thumb", "thumbbe", "arm64", "arm64be", "x16", "x32", "x64"))
    parser.add_argument("code", nargs="?", help="hexadecimal machine code")
    parser.add_argument("address", nargs="?", default="0", help="hexadecimal start address")
    args = parser.parse_args(argv)
    try:
        import capstone as cs
        if args.version:
            print(f"cstool / Python Capstone {cs.__version__}")
            return 0
        if args.arch is None or args.code is None:
            parser.error("arch and code are required")
        modes = {
            "arm": (cs.CS_ARCH_ARM, cs.CS_MODE_ARM),
            "armbe": (cs.CS_ARCH_ARM, cs.CS_MODE_ARM | cs.CS_MODE_BIG_ENDIAN),
            "thumb": (cs.CS_ARCH_ARM, cs.CS_MODE_THUMB),
            "thumbbe": (cs.CS_ARCH_ARM, cs.CS_MODE_THUMB | cs.CS_MODE_BIG_ENDIAN),
            "arm64": (cs.CS_ARCH_ARM64, cs.CS_MODE_LITTLE_ENDIAN),
            "arm64be": (cs.CS_ARCH_ARM64, cs.CS_MODE_BIG_ENDIAN),
            "x16": (cs.CS_ARCH_X86, cs.CS_MODE_16),
            "x32": (cs.CS_ARCH_X86, cs.CS_MODE_32),
            "x64": (cs.CS_ARCH_X86, cs.CS_MODE_64),
        }
        code = bytes.fromhex(args.code)
        address = int(args.address, 16)
        if not code or address < 0:
            raise ValueError("expected code and a non-negative address")
        consumed = 0
        for instruction in cs.Cs(*modes[args.arch]).disasm(code, address):
            consumed += instruction.size
            print(f"{instruction.address:x}  {instruction.bytes.hex(' '):47}  {instruction.mnemonic}\t{instruction.op_str}")
        if consumed != len(code):
            raise ValueError(f"decoded {consumed} of {len(code)} bytes")
    except (ImportError, ValueError) as error:
        print(f"cstool: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
