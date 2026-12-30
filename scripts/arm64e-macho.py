#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later

"""Marks an arm64 library, as the NDK's lld links it, as the arm64e one that a process of iOS's
own loads: python3 scripts/arm64e-macho.py LIBRARY

ikernel runs arm64e with the pointer authentication keys off, so plain arm64 code is right there;
the CPU subtype and the format of the pointers dyld binds and rebases are what differ. It keeps
them unsigned, those into the library itself (an Objective-C class has some) as well."""
import struct
import sys

PTR_64_OFFSET, PTR_64, ARM64E_USERLAND24 = 6, 2, 12


def convert(data):
    data = bytearray(data)
    magic, cpu, subtype, _, count = struct.unpack_from("<5I", data)
    if (magic, cpu, subtype) != (0xFEEDFACF, 0x0100000C, 0):
        raise ValueError("not an arm64 Mach-O file")
    at, fixups, segments = 32, None, []
    for _ in range(count):
        command, length = struct.unpack_from("<II", data, at)
        if command == 0x19:
            segments.append(struct.unpack_from("<4Q", data, at + 24))
        if command == 0x80000034:
            fixups = struct.unpack_from("<I", data, at + 8)[0]
        if command in (0x22, 0x80000022):
            raise ValueError("no chained fixups")
        at += length
    if fixups is None:
        raise ValueError("no chained fixups")
    starts = fixups + struct.unpack_from("<I", data, fixups + 4)[0]
    bound = 0
    for i in range(struct.unpack_from("<I", data, starts)[0]):
        info = struct.unpack_from("<I", data, starts + 4 + 4 * i)[0]
        if not info:
            continue
        info += starts
        _, page, form, _, _, pages = struct.unpack_from("<IHHQIH", data, info)
        if form not in (PTR_64, PTR_64_OFFSET):
            raise ValueError(f"pointer format {form}")
        struct.pack_into("<H", data, info + 6, ARM64E_USERLAND24)
        for p in range(pages):
            start = struct.unpack_from("<H", data, info + 22 + 2 * p)[0]
            if start == 0xFFFF:
                continue
            where = segments[i][2] + p * page + start
            while True:
                old = struct.unpack_from("<Q", data, where)[0]
                ordinal, addend, step = old & 0xFFFFFF, old >> 24 & 0xFF, (old >> 51 & 0xFFF) * 4
                if step % 8 or where % 8:
                    raise ValueError("a pointer that is not aligned")
                new = ordinal | addend << 32 | 1 << 62
                if not old >> 63:  # a rebase: its target counts from the header, where the library's addresses start
                    if segments[0][0]:
                        raise ValueError("a library that is not linked at 0")
                    new = old & 0xFFFFFFFFF | (old >> 36 & 0xFF) << 43
                struct.pack_into("<Q", data, where, new | step // 8 << 51)
                bound += 1
                if not step:
                    break
                where += step
    struct.pack_into("<I", data, 8, 0x80000002)
    return bytes(data), bound


if __name__ == "__main__":
    with open(sys.argv[1], "rb") as f:
        converted, bound = convert(f.read())
    with open(sys.argv[1], "wb") as f:
        f.write(converted)
    print(f"{sys.argv[1]}: arm64e, {bound} pointers bound")
