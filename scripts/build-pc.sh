#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# iDroidPC.exe (tools/pc): scripts/build-pc.sh KERNEL BUSYBOX FWPREP_ARM64 [OUT]
#   KERNEL        an arm64 Linux Image (Ubuntu's linux-image-unsigned-*-generic) with virtio,
#                 ext4 and the pl011 console built in
#   BUSYBOX       a static arm64 busybox (Ubuntu's busybox-static)
#   FWPREP_ARM64  tools/fwprep built static for arm64 Linux
# after scripts/build.sh (build/android/ikernel, static) and scripts/build-fwprep.sh host.
set -e
cd "$(dirname "$0")/.."
W=build/pc; OUT="${4:-$W/iDroidPC.exe}"; rm -rf $W; mkdir -p $W/root/bin $W/root/ctl $W/root/etc $W/root/proc $W/root/sys $W/root/dev $W/root/tmp $W/payload
cp tools/pc/vm/init $W/root/init; cp "$2" $W/root/bin/busybox; cp "$3" $W/root/ctl/fwprep; cp build/android/ikernel $W/root/ctl/ikernel
"${NDK_BIN:?the NDK's bin directory}/aarch64-linux-android33-clang" -O2 -Wall -Wextra -Werror -static tools/pc/vm/panelport.c -o $W/root/ctl/panelport
"$NDK_BIN/aarch64-linux-android33-clang" -O2 -Wall -Wextra -Werror -static tools/pc/vm/batteryport.c -o $W/root/ctl/batteryport
"$NDK_BIN/llvm-strip" $W/root/ctl/ikernel $W/root/ctl/panelport $W/root/ctl/batteryport
# iOS 16's wallpapers as PNG (tools/heicpng, static), where it is built.
[ ! -f build/pc-heicpng ] || { cp build/pc-heicpng $W/root/ctl/heicpng; cat build/android/heicpng-LICENSES.txt > $W/heicpng-notices.txt; }
printf 'u10234:x:10234:10234::/:/bin/sh\nroot:x:0:0::/:/bin/sh\n' > $W/root/etc/passwd
printf 'u10234:x:10234:\nroot:x:0:\n' > $W/root/etc/group
chmod 755 $W/root/init $W/root/bin/busybox $W/root/ctl/*
(cd $W/root && find . | LC_ALL=C sort | cpio -o -H newc -R 0:0 2>/dev/null | gzip -9n) > $W/payload/initrd.gz
gzip -9nc "$1" > $W/payload/Image.gz
# Our build of the emulator (tools/pc/qemu), where there is one: without it the PC uses Ubuntu's.
[ -z "$QEMU" ] || { mkdir $W/payload/emulator; strip -o $W/payload/emulator/qemu-system-aarch64 "$QEMU"; }
cp tools/pc/wsl/* docker/fetch-firmware.py docker/web-panel.py LICENSE $W/payload/; cp build/host/fwprep $W/payload/fwprep
cp tools/pc/NOTICES.txt $W/payload/; [ ! -f $W/heicpng-notices.txt ] || cat $W/heicpng-notices.txt >> $W/payload/NOTICES.txt
sed -i 's/iDroid (Docker)/iOS 16/' $W/payload/web-panel.py
tar -C $W/payload --owner=0 --group=0 --sort=name --mtime=@0 -czf tools/pc/payload.tar.gz .
(cd tools/pc && GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags='-s -w' -o "$OLDPWD/$OUT" .)
ls -la "$OUT"
