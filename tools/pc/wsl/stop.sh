#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Closes iOS so that its disk is whole.
cd /opt/idroid
pgrep -x qemu-system-aar > /dev/null || exit 0
printf 'stop\n' | socat -t 2 - UNIX-CONNECT:ctl.sock > /dev/null 2>&1
for _ in $(seq 40); do pgrep -x qemu-system-aar > /dev/null || exit 0; sleep 1; done
echo "iOS did not close in time."; pkill -x qemu-system-aar
