#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# gpu-host for iDroidPC (tools/pc): static, for the PCI device QEMU gives the machine, in place
# of the library (gpu/host/pci_device.cpp): scripts/build-gpu-pc.sh REIMS_VGPU NDK_BIN [OUT]
set -e
cd "$(dirname "$0")/.."
R="$1"; OUT="${3:-build/pcgpu/gpu-host}"; mkdir -p "$(dirname "$OUT")"
"$2/aarch64-linux-android33-clang++" -std=c++17 -O2 -g -Wall -Wextra -Werror -Wno-unused-parameter \
    -DIDROID_PCI_DEVICE -I "$R/crates/reims-vgpu-graphics/include" -I "$R/crates/reims-vgpu-c/include" \
    -I "$R/guest/kext/src" -I kernel gpu/host/gpu-host.cpp gpu/host/pci_device.cpp -static -ldl -o "$OUT"
"$2/llvm-strip" "$OUT"
