#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Starts iOS in the emulated arm64 machine, and the web page that shows it (port 8016).
set -uo pipefail
cd /opt/idroid
exec 9> lock; flock 9
pgrep -x qemu-system-aar > /dev/null && { echo "iOS is already running."; exit 3; }
mkdir -p state; rm -f state/ram.part state/ram.used
mb=$(( $(awk '/^MemTotal/{print $2}' /proc/meminfo) / 1024 ))
mem=$(( mb - 2300 )); [ $mem -gt 8192 ] && mem=8192
cpus=$(nproc); [ "$cpus" -gt 8 ] && cpus=8
# iDroid's own build of the emulator (tools/pc/qemu), where it runs here; else Ubuntu's.
qemu=/opt/idroid/emulator/qemu-system-aarch64
emulator=$($qemu --version 2> /dev/null) && emulator="$emulator $(stat -c %s $qemu)" || { qemu=qemu-system-aarch64; emulator=$($qemu --version); }
emulator=$(printf '%s' "$emulator" | tr '\n' ' ')
# A frozen iOS wakes only in the machine it was frozen in (state/machine).
if [ -f state/ram ]; then
  { read -r oldcpus oldmem; read -r oldemulator; } < state/machine
  if [ "$emulator" = "$oldemulator" ] && [ "$oldmem" -le $(( mb - 1000 )) ]; then cpus=$oldcpus; mem=$oldmem
  else echo "iOS cannot be woken on this PC as it is now: it starts from the beginning."; rm -f state/ram; fi
fi
[ $mem -lt 3500 ] && { echo "Not enough memory: Linux has $mb MB, iOS needs at least 5800 MB. Close other programs."; exit 4; }
printf '%s %s\n%s\n' "$cpus" "$mem" "$emulator" > state/machine.now
# What an earlier start left behind, or is still about to end: its page holds the port.
for _ in $(seq 20); do pkill -f '^python3 web-panel.py' || break; sleep 0.25; done
python3 web-panel.py --panel-host 127.0.0.1 --panel-port 27042 --listen-host 0.0.0.0 --listen-port 8016 > web.log 2>&1 &
web=$!
# A battery that does not answer must not keep iOS from starting.
battery() {
  ./battery.sh > "$1.new" 2> /dev/null < /dev/null 9>&- &
  local b=$!
  for _ in $(seq 20); do kill -0 $b 2> /dev/null || { cat "$1.new"; return; }; sleep 0.1; done
  kill -9 $b 2> /dev/null
}
battery=$(battery state/battery)
machine() {
  rm -f ctl.sock qmp.sock console.log; touch console.log
  tail -n +1 -F console.log 2> /dev/null > >(grep --line-buffered '^PC: ') &
  told=$!
  "$qemu" -M virt -cpu "${IDROID_CPU:-max,pauth-impdef=on,sve=off,sme=off,cntfrq=24000000}" -accel tcg,thread=multi,tb-size=1024 -smp "$cpus" -m "$mem" \
    -display none -qmp unix:qmp.sock,server=on,wait=off -serial file:console.log -no-reboot -kernel Image.gz -initrd initrd.gz \
    -append "console=ttyAMA0 quiet mitigations=off panic=1 now=$(date +%s) hz=60 battery=$battery ${IDROID_ARGS:-}" \
    -drive file=ios.img,format=raw,if=none,id=a,cache=writeback,discard=unmap -device virtio-blk-pci,drive=a \
    -device virtio-serial-pci -chardev socket,id=c,path=ctl.sock,server=on,wait=off -device virtconsole,chardev=c \
    -chardev socket,id=p,host=127.0.0.1,port=27042,server=on,wait=off -device virtserialport,chardev=p,name=panel \
    -netdev user,id=n -device virtio-net-pci,netdev=n,romfile= "$@" < /dev/null 2> qemu.log 9>&- &
  vm=$!
}
echo "Emulated phone: $cpus cores, $mem MB of memory"
if [ -f state/ram ]; then
  echo "Waking iOS..."
  machine -incoming defer
  if python3 vmctl.py wake; then echo "iOS is awake."
  elif [ -f state/ram ]; then
    # Nothing ran yet, so the disk is as it was: a start from the beginning is safe.
    echo "It could not be woken: it starts from the beginning."
    kill $vm; wait $vm; kill $told; rm -f state/ram; machine
  else
    echo "It stopped while waking: open iDroidPC again."; kill $vm
  fi
else machine; fi
flock -u 9
# The battery's readings, as they change.
(sent=
while kill -0 $vm 2> /dev/null; do
  now=$(battery state/battery)
  [ -n "$now" ] && [ "$now" != "$sent" ] && printf 'battery %s\n' "$now" | timeout 5 socat -t 1 - UNIX-CONNECT:ctl.sock > /dev/null 2>&1 && sent=$now
  sleep 30
done) > /dev/null 2>&1 9>&- &
readings=$!
wait $vm
code=$?
sleep 1; kill $web $readings $told 2> /dev/null
[ $code = 0 ] || tail -3 qemu.log
exit $code
