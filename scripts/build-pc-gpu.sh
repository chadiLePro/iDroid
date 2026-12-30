#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# iDroidPC-GPU.exe (tools/pc/gpu): scripts/build-pc-gpu.sh QEMU_EXE MODULES BUNDLE [OUT]
#   QEMU_EXE  qemu-system-aarch64.exe with reims-graphics-pci, linked statically
#   MODULES   a directory with the kernel's iommufd, vfio, vfio-pci-core, vfio-pci and
#             virtio_input modules (.ko)
#   BUNDLE    reims-graphics.bundle, the iPhone's side of the GPU, as the app has it
# after scripts/build-pc.sh (its files and kernel) and scripts/build-gpu-pc.sh (gpu-host).
set -e
cd "$(dirname "$0")/.."
W=build/pcgpu; OUT="${4:-$W/iDroidPC-GPU.exe}"; rm -rf $W/root $W/payload; cp -a build/pc/root $W/root; mkdir $W/payload
"${NDK_BIN:?the NDK's bin directory}/aarch64-linux-android33-clang" -O2 -Wall -Wextra -Werror -static tools/pc/vm/panelinput.c -o $W/root/ctl/panelinput
"$NDK_BIN/llvm-strip" -o $W/root/ctl/gpu-host $W/gpu-host; "$NDK_BIN/llvm-strip" $W/root/ctl/panelinput
cp tools/pc/vm/init $W/root/init; cp "$2"/*.ko $W/root/ctl/; cp -r "$3" $W/root/ctl/reims-graphics.bundle
chmod 755 $W/root/init $W/root/ctl/gpu-host $W/root/ctl/panelinput
(cd $W/root && find . | LC_ALL=C sort | cpio -o -H newc -R 0:0 2>/dev/null | gzip -9n) > $W/payload/initrd.gz
cp build/pc/payload/Image.gz $W/payload/; cp "$1" $W/payload/qemu-system-aarch64.exe; cp LICENSE build/pc/payload/NOTICES.txt $W/payload/
rm -f tools/pc/gpu/payload.zip; (cd $W/payload && zip -q9X ../../../tools/pc/gpu/payload.zip ./*)
(cd tools/pc/gpu && GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags='-s -w' -o "$OLDPWD/$OUT" .)
ls -la "$OUT"
