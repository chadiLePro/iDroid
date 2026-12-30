#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# First run on a PC, inside the iDroidPC WSL system: the emulator, iOS 16.6.1 from Apple, and
# the disk made of it (ios.img). Can be stopped and run again: it goes on where it was.
set -euo pipefail
cd /opt/idroid
[ -f ios.img ] && exit 0
export DEBIAN_FRONTEND=noninteractive LC_ALL=C.UTF-8
if ! command -v qemu-system-aarch64 > /dev/null || ! python3 -c 'import PIL' 2> /dev/null || [ ! -e /lib/x86_64-linux-gnu/libz.so.1 ]; then
  echo "[1/4] Installing the emulator..."
  apt-get update -qq
  apt-get install -y -qq --no-install-recommends ca-certificates qemu-system-arm python3 python3-pil e2fsprogs zlib1g socat > apt.log 2>&1 || { tail -5 apt.log; exit 1; }
fi
echo "[2/4] Downloading iOS 16.6.1 from Apple (6.4 GB)..."
python3 fetch-firmware.py --device iPhone14,7 --out fw
echo "[3/4] Preparing iOS (a few minutes)..."
rm -rf build; mkdir -p build/w
./fwprep install -keep -firmware fw -root /opt/idroid/build/w/root -ikernel /opt/idroid/no-disk > install.log 2>&1 || { grep -v '^progress' install.log | tail -5; exit 1; }
rm -rf build/w/disks build/w/fwprep-scratch
# A PC gives iOS no Bluetooth chip: its service would end and start again for ever.
python3 - build/w/root/private/var/db/com.apple.xpc.launchd/disabled.plist <<'PY'
import plistlib, sys
with open(sys.argv[1], "rb") as f:
    off = plistlib.load(f)
off["com.apple.bluetoothd"] = True
with open(sys.argv[1], "wb") as f:
    plistlib.dump(off, f)
PY
echo "[4/4] Making the iOS disk..."
chown -R -h 10234:10234 build/w
rm -f ios.img.part; truncate -s 48G ios.img.part
mkfs.ext4 -q -F -m 0 -N 2000000 -d build/w ios.img.part &
while sleep 10; kill -0 $! 2> /dev/null; do echo "      $(( $(stat -c %b ios.img.part) / 2097152 )) of about 12 GB"; done
wait $!
mv ios.img.part ios.img
rm -rf build fw
echo "iOS is ready."
