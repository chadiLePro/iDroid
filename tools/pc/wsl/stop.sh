#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Closes iOS: frozen as it is, so that it opens again in seconds; or shut down with its disk
# whole, where that is asked for (stop.sh off) or it cannot be frozen.
cd /opt/idroid
exec 9> lock; flock 9
running() { pgrep -x qemu-system-aar > /dev/null; }
running || exit 0
if [ "${1:-}" != off ] && [ -S qmp.sock ]; then
  echo "Freezing iOS to the disk..."
  python3 vmctl.py freeze && { for _ in $(seq 20); do running || exit 0; sleep 0.5; done; }
fi
printf 'stop\n' | socat -t 2 - UNIX-CONNECT:ctl.sock > /dev/null 2>&1
for _ in $(seq 40); do running || exit 0; sleep 1; done
echo "iOS did not close in time."; pkill -x qemu-system-aar
