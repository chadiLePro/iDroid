#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Make guest binaries built with iOS 27's SDK load on iOS 16 as well.

    scripts/ios16-guest.py [--weak SYMBOL]... [--weak-lib PATH]... FILE...

Each file is changed in place, in every slice of it:
  - the named imports, and the named libraries, become weak: dyld gives them no address where
    iOS 16 lacks them, instead of ending the process;
  - __DATA_CONST loses SG_READ_ONLY where it holds Objective-C protocol references: iOS 16's
    libobjc still writes __objc_protorefs after dyld made the segment read-only;
  - the pages changed are hashed again in the code directories. The signature has to be an
    ad-hoc one, as those of iDroid's guest parts are.
A file with nothing to change is left as it is. Fails if a named import or library is in none of
the files, or if a page's old hash is not the one signed.
"""
import argparse
import hashlib
import struct
import sys

LC_SEGMENT_64, LC_CODE_SIGNATURE, LC_CHAINED_FIXUPS = 0x19, 0x1D, 0x80000034
LC_LOAD_DYLIB, LC_LOAD_WEAK_DYLIB = 0xC, 0x80000018
SG_READ_ONLY = 0x10
CSMAGIC_EMBEDDED, CSMAGIC_CODEDIRECTORY, CSMAGIC_CMS = 0xFADE0CC0, 0xFADE0C02, 0xFADE0B01
HASHES = {1: ("sha1", 20), 2: ("sha256", 32), 3: ("sha256", 20), 4: ("sha384", 48)}


def text(b, at):
    return bytes(b[at:b.index(b"\0", at)]).decode()


def slices(b):
    magic = struct.unpack_from(">I", b)[0]
    if magic == 0xCAFEBABE:
        for i in range(struct.unpack_from(">I", b, 4)[0]):
            offset, size = struct.unpack_from(">II", b, 8 + 20 * i + 8)
            yield offset, size
    elif struct.unpack_from("<I", b)[0] == 0xFEEDFACF:
        yield 0, len(b)
    else:
        raise ValueError("not a 64-bit Mach-O")


def rehash(new, old, signature):
    """Hash the pages of `new` that differ from `old` again, checking `old`'s hash first."""
    magic, _, count = struct.unpack_from(">III", new, signature)
    if magic != CSMAGIC_EMBEDDED:
        raise ValueError("no embedded signature")
    blobs = [struct.unpack_from(">II", new, signature + 12 + 8 * i) for i in range(count)]
    for _, at in blobs:
        magic, length = struct.unpack_from(">II", new, signature + at)
        if magic == CSMAGIC_CMS and length > 8:
            raise ValueError("signed with a certificate: only ad-hoc signatures can be made again")
    changed = 0
    for _, at in blobs:
        cd = signature + at
        if struct.unpack_from(">I", new, cd)[0] != CSMAGIC_CODEDIRECTORY:
            continue
        hashes, = struct.unpack_from(">I", new, cd + 16)
        slots, limit = struct.unpack_from(">II", new, cd + 28)
        size, kind, _, shift = struct.unpack_from("4B", new, cd + 36)
        name, length = HASHES[kind]
        if size != length:
            raise ValueError("hash size")
        page = 1 << shift
        for i in range(slots):
            end = min((i + 1) * page, limit)
            if new[i * page:end] == old[i * page:end]:
                continue
            slot = cd + hashes + i * size
            if hashlib.new(name, old[i * page:end]).digest()[:size] != bytes(old[slot:slot + size]):
                raise ValueError(f"page {i} is not what was signed")
            new[slot:slot + size] = hashlib.new(name, new[i * page:end]).digest()[:size]
            changed += 1
    return changed


def patch(b, weak, weak_libs):
    """One slice `b`, patched; what was done, as words."""
    old, b, done, signature = bytes(b), bytearray(b), [], None
    commands, = struct.unpack_from("<I", b, 16)
    at = 32
    for _ in range(commands):
        cmd, size = struct.unpack_from("<II", b, at)
        if cmd == LC_LOAD_DYLIB:
            name = text(b, at + struct.unpack_from("<I", b, at + 8)[0])
            if name in weak_libs:
                struct.pack_into("<I", b, at, LC_LOAD_WEAK_DYLIB)
                done.append(name)
        elif cmd == LC_CODE_SIGNATURE:
            signature, = struct.unpack_from("<I", b, at + 8)
        elif cmd == LC_SEGMENT_64 and text(bytes(b[at + 8:at + 24]) + b"\0", 0) == "__DATA_CONST":
            count, flags = struct.unpack_from("<II", b, at + 64)
            sections = {text(bytes(b[p:p + 16]) + b"\0", 0) for p in range(at + 72, at + 72 + 80 * count, 80)}
            if flags & SG_READ_ONLY and "__objc_protorefs" in sections:
                struct.pack_into("<I", b, at + 68, flags & ~SG_READ_ONLY)
                done.append("SG_READ_ONLY")
        elif cmd == LC_CHAINED_FIXUPS:
            base, = struct.unpack_from("<I", b, at + 8)
            _, _, imports, symbols, count, form, compressed = struct.unpack_from("<7I", b, base)
            if compressed or form not in (1, 2, 3):
                raise ValueError("chained fixups of an unknown form")
            for i in range(count):
                entry = base + imports + i * {1: 4, 2: 8, 3: 16}[form]
                word, = struct.unpack_from("<Q" if form == 3 else "<I", b, entry)
                name = text(b, base + symbols + (word >> (32 if form == 3 else 9)))
                bit = 1 << (16 if form == 3 else 8)
                if name in weak and not word & bit:
                    struct.pack_into("<Q" if form == 3 else "<I", b, entry, word | bit)
                    done.append(name)
        at += size
    if done:
        if signature is None:
            raise ValueError("not signed")
        rehash(b, old, signature)
    return b, done


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--weak", action="append", default=[], metavar="SYMBOL")
    p.add_argument("--weak-lib", action="append", default=[], metavar="PATH")
    p.add_argument("files", nargs="+")
    args = p.parse_args()
    found = set()
    for path in args.files:
        with open(path, "rb") as f:
            b = bytearray(f.read())
        told = []
        try:
            for offset, size in list(slices(b)):
                b[offset:offset + size], done = patch(b[offset:offset + size], args.weak, args.weak_lib)
                told += done
        except (ValueError, struct.error, KeyError) as e:
            sys.exit(f"ios16-guest.py: {path}: {e}")
        if told:
            with open(path, "wb") as f:
                f.write(b)
        found.update(told)
        print(f"{path}: {', '.join(told) if told else 'nothing to change'}")
    missing = set(args.weak) | set(args.weak_lib)
    missing -= found
    if missing:
        sys.exit("ios16-guest.py: not imported strongly by any file: " + ", ".join(sorted(missing)))


if __name__ == "__main__":
    main()
