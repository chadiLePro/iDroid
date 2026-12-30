#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Signs a thin arm64 Mach-O without a signature ad hoc: sign-macho.py FILE IDENTIFIER ENTITLEMENTS."""
import hashlib, struct, sys

PAGE = 4096


def blob(magic, body):
    return struct.pack(">II", magic, 8 + len(body)) + body


def sign(data, identifier, entitlements):
    data = bytearray(data)
    magic, _, _, _, count, size = struct.unpack_from("<6I", data)
    if magic != 0xFEEDFACF:
        raise ValueError("not a thin 64-bit Mach-O")
    at, linkedit, text, first = 32, None, None, len(data)
    for _ in range(count):
        command, length = struct.unpack_from("<II", data, at)
        if command == 0x1D:
            raise ValueError("already signed")
        if command == 0x19:
            name = data[at + 8:at + 24].rstrip(b"\0")
            if name == b"__LINKEDIT":
                linkedit = at
            if name == b"__TEXT":
                text = struct.unpack_from("<QQ", data, at + 40)
                for s in range(struct.unpack_from("<I", data, at + 64)[0]):
                    first = min(first, struct.unpack_from("<I", data, at + 72 + 80 * s + 48)[0])
        at += length
    if at != 32 + size or at + 16 > first or linkedit is None or text is None:
        raise ValueError("no room for the signature's load command")
    data += bytes(-len(data) % 16)
    limit = len(data)
    name = identifier.encode() + b"\0"
    pages = (limit + PAGE - 1) // PAGE
    requirements = blob(0xFADE0C01, struct.pack(">I", 0))
    rights = blob(0xFADE7171, entitlements)
    hashes = 88 + len(name) + 5 * 32
    directory = 88 + len(name) + (5 + pages) * 32
    start = 12 + 8 * 4
    total = start + directory + len(requirements) + len(rights) + 8
    struct.pack_into("<4I", data, at, 0x1D, 16, limit, total)
    struct.pack_into("<II", data, 16, count + 1, size + 16)
    offset = struct.unpack_from("<Q", data, linkedit + 40)[0]
    filesize = limit + total - offset
    struct.pack_into("<Q", data, linkedit + 32, (filesize + 0x3FFF) & ~0x3FFF)
    struct.pack_into("<Q", data, linkedit + 48, filesize)
    special = [hashlib.sha256(rights).digest(), bytes(32), bytes(32), hashlib.sha256(requirements).digest(), bytes(32)]
    body = struct.pack(">9I4B4IQ3Q", 0xFADE0C02, directory, 0x20400, 2, hashes, 88, 5, pages, limit,
                       32, 2, 0, 12, 0, 0, 0, 0, 0, text[0], text[1], 1)
    assert len(body) == 88
    code = b"".join(hashlib.sha256(data[i:min(i + PAGE, limit)]).digest() for i in range(0, limit, PAGE))
    out, index, where = b"", b"", start
    for slot, part in ((0, body + name + b"".join(special) + code), (2, requirements), (5, rights),
                       (0x10000, blob(0xFADE0B01, b""))):
        index += struct.pack(">II", slot, where)
        where += len(part)
        out += part
    signature = struct.pack(">III", 0xFADE0CC0, total, 4) + index + out
    assert len(signature) == total
    return bytes(data) + signature


if __name__ == "__main__":
    path, identifier, entitlements = sys.argv[1:]
    with open(path, "rb") as f, open(entitlements, "rb") as e:
        signed = sign(f.read(), identifier, e.read())
    with open(path, "wb") as f:
        f.write(signed)
