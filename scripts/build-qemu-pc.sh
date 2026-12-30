#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# The emulator iDroidPC carries, for Ubuntu 24.04 (its libglib2.0, libslirp, libzstd and zlib):
# scripts/build-qemu-pc.sh QEMU_SOURCE BUILD_DIR
#   QEMU_SOURCE   a copy of reims-vgpu's vendor/qemu (scripts/gpu-sources.sh), whose working
#                 tree this patches with tools/pc/qemu/*.patch
set -e
P="$(cd "$(dirname "$0")/../tools/pc/qemu" && pwd)"
SRC="$(cd "$1" && pwd)"; mkdir -p "$2"; cd "$2"
# Two of them change the same files, so a tree says itself which are in it.
for p in "$P"/*.patch; do
  n="$(sha256sum < "$p")"; grep -qsF "$n" "$SRC/.idroid-patches" && continue
  patch -d "$SRC" -p1 -N --dry-run -s < "$p" > /dev/null || { echo "$p does not apply"; exit 1; }
  patch -d "$SRC" -p1 -N -s < "$p"; echo "$n" >> "$SRC/.idroid-patches"
done
"$SRC/configure" --target-list=aarch64-softmmu --without-default-features --enable-system --enable-tcg \
  --enable-slirp --enable-zstd --disable-qom-cast-debug --disable-docs --disable-werror --enable-fdt=internal \
  --extra-cflags="-O2 -march=x86-64-v2"
ninja qemu-system-aarch64
