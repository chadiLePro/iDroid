#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Download one stored member of a remote IPSW (a zip) with HTTP ranges, not the whole file.
   scripts/ipsw-member.py URL MEMBER OUT"""
import struct
import subprocess
import sys


def rng(url, start, end):
    return subprocess.run(["curl", "-sfL", "--retry", "5", "-r", f"{start}-{end}", url],
                          check=True, capture_output=True).stdout


def size(url):
    out = subprocess.run(["curl", "-sfIL", url], check=True, capture_output=True, text=True).stdout
    return [int(l.split(":")[1]) for l in out.lower().splitlines() if l.startswith("content-length")][-1]


def main():
    url, member, out = sys.argv[1:4]
    total = size(url)
    tail = rng(url, total - 65536, total - 1)
    eocd = tail.rfind(b"PK\x05\x06")
    cd_size, cd_off = struct.unpack("<II", tail[eocd + 12:eocd + 20])
    z = tail.rfind(b"PK\x06\x06")
    if z >= 0:
        cd_size, cd_off = struct.unpack("<QQ", tail[z + 40:z + 56])
    cd = rng(url, cd_off, cd_off + cd_size - 1)
    p = 0
    while p < len(cd) and cd[p:p + 4] == b"PK\x01\x02":
        method = struct.unpack("<H", cd[p + 10:p + 12])[0]
        csize, usize = struct.unpack("<II", cd[p + 20:p + 28])
        n, m, k = struct.unpack("<HHH", cd[p + 28:p + 34])
        loff = struct.unpack("<I", cd[p + 42:p + 46])[0]
        name = cd[p + 46:p + 46 + n].decode()
        extra = cd[p + 46 + n:p + 46 + n + m]
        if name.endswith(member):
            vals = []
            e = 0
            while e + 4 <= len(extra):
                tag, ln = struct.unpack("<HH", extra[e:e + 4])
                if tag == 1:
                    vals = list(struct.unpack("<" + "Q" * (ln // 8), extra[e + 4:e + 4 + ln - ln % 8]))
                e += 4 + ln
            if usize == 0xFFFFFFFF: usize = vals.pop(0)
            if csize == 0xFFFFFFFF: csize = vals.pop(0)
            if loff == 0xFFFFFFFF: loff = vals.pop(0)
            if method != 0:
                sys.exit(f"{name} is compressed")
            lh = rng(url, loff, loff + 29)
            ln, lm = struct.unpack("<HH", lh[26:30])
            start = loff + 30 + ln + lm
            print(f"{name}: {csize} bytes at {start}", flush=True)
            subprocess.run(["curl", "-sfL", "--retry", "5", "-r", f"{start}-{start + csize - 1}", "-o", out, url],
                           check=True)
            return
        p += 46 + n + m + k
    sys.exit(f"no {member} in the IPSW")


if __name__ == "__main__":
    main()
