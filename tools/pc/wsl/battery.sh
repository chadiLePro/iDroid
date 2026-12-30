#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# The PC's battery as Windows gives it to Linux, in the order of kernel/battery.h's Report:
# PERCENT,STATUS,PLUGGED,PRESENT,TEMPERATURE,VOLTAGE,CURRENT,CHARGE,CYCLES
# Nothing where the PC tells of none. What it does not measure stays unknown (-1) or 0.
dir=${IDROID_POWER:-/sys/class/power_supply}
get() { local v; v=$(cat "$1" 2> /dev/null) && [[ $v =~ ^-?[0-9]+$ ]] && echo "$v" || echo "$2"; }
for b in "$dir"/*; do
  [ "$(cat "$b/type" 2> /dev/null)" = Battery ] || continue
  percent=$(get "$b/capacity" -1)
  [ "$percent" -ge 0 ] && [ "$percent" -le 100 ] || continue
  case $(cat "$b/status" 2> /dev/null) in
    Charging) status=2 ;; Discharging) status=3 ;; Not\ charging) status=4 ;; Full) status=5 ;; *) status=1 ;;
  esac
  plugged=0; [ $status = 2 ] && plugged=1
  for a in "$dir"/*; do [ "$(cat "$a/type" 2> /dev/null)" = Mains ] && [ "$(get "$a/online" 0)" = 1 ] && plugged=1; done
  current=$(( $(get "$b/current_now" 0) / 1000 )); current=${current#-}; [ $status = 3 ] && current=-$current
  charge=$(get "$b/charge_now" -1); [ "$charge" -gt 0 ] && charge=$(( charge / 1000 )) || charge=-1
  cycles=$(get "$b/cycle_count" 0); [ "$cycles" -gt 0 ] || cycles=-1
  echo "$percent,$status,$plugged,1,$(get "$b/temp" 0),$(( $(get "$b/voltage_now" 0) / 1000 )),$current,$charge,$cycles"
  exit
done
