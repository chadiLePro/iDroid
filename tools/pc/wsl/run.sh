#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Starts iOS in the emulated arm64 machine, and the web page that shows it (port 8016).
set -uo pipefail
cd /opt/idroid
pgrep -x qemu-system-aar > /dev/null && { echo "iOS is already running."; exit 3; }
mb=$(( $(awk '/^MemTotal/{print $2}' /proc/meminfo) / 1024 ))
mem=$(( mb - 2300 )); [ $mem -gt 8192 ] && mem=8192
[ $mem -lt 3500 ] && { echo "Not enough memory: Linux has $mb MB, iOS needs at least 5800 MB. Close other programs."; exit 4; }
cpus=$(nproc); [ "$cpus" -gt 8 ] && cpus=8
rm -f ctl.sock console.log; touch console.log
python3 web-panel.py --panel-host 127.0.0.1 --panel-port 27042 --listen-host 0.0.0.0 --listen-port 8016 > web.log 2>&1 &
web=$!
tail -n +1 -F console.log 2> /dev/null | grep --line-buffered '^PC: ' &
echo "Emulated phone: $cpus cores, $mem MB of memory"
qemu-system-aarch64 -M virt -cpu max,pauth-impdef=on -accel tcg,thread=multi,tb-size=1024 -smp "$cpus" -m "$mem" \
  -display none -monitor none -serial file:console.log -no-reboot -kernel Image.gz -initrd initrd.gz \
  -append "console=ttyAMA0 quiet mitigations=off panic=1 now=$(date +%s) hz=60" \
  -drive file=ios.img,format=raw,if=none,id=a,cache=writeback,discard=unmap -device virtio-blk-pci,drive=a \
  -device virtio-serial-pci -chardev socket,id=c,path=ctl.sock,server=on,wait=off -device virtconsole,chardev=c \
  -netdev user,id=n,hostfwd=tcp:127.0.0.1:27042-:27042 -device virtio-net-pci,netdev=n,romfile= < /dev/null 2> qemu.log
code=$?
sleep 1; kill $web 2> /dev/null; pkill -x tail
[ $code = 0 ] || tail -3 qemu.log
exit $code
