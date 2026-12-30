// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
	"fmt"
	"syscall"
	"unsafe"
)

func freeBytes(dir string) (uint64, error) {
	p, err := syscall.UTF16PtrFromString(dir)
	if err != nil {
		return 0, err
	}
	var free uint64
	r, _, err := syscall.NewLazyDLL("kernel32.dll").NewProc("GetDiskFreeSpaceExW").Call(
		uintptr(unsafe.Pointer(p)), uintptr(unsafe.Pointer(&free)), 0, 0)
	if r == 0 {
		return 0, err
	}
	return free, nil
}

// freeMemory is what programs can still take without swapping; 0: not known.
func freeMemory() uint64 {
	var m struct {
		length, load                                                 uint32
		total, avail, totalPage, availPage, totalV, availV, extended uint64
	}
	m.length = uint32(unsafe.Sizeof(m))
	if r, _, _ := syscall.NewLazyDLL("kernel32.dll").NewProc("GlobalMemoryStatusEx").Call(uintptr(unsafe.Pointer(&m))); r == 0 {
		return 0
	}
	return m.avail
}

// battery is the PC's, as tools/pc/vm/batteryport.c takes it:
// PERCENT,STATUS,PLUGGED,PRESENT,TEMPERATURE,VOLTAGE,CURRENT,CHARGE,CYCLES
// Windows tells the first four here; the others are not known. Empty: no battery.
func battery() string {
	var s struct {
		ac, flag, percent, saver uint8
		left, full               uint32
	}
	r, _, _ := syscall.NewLazyDLL("kernel32.dll").NewProc("GetSystemPowerStatus").Call(uintptr(unsafe.Pointer(&s)))
	if r == 0 || s.flag == 255 || s.flag&128 != 0 || s.percent > 100 {
		return ""
	}
	status, plugged := 3, 0
	if s.ac == 1 {
		status, plugged = 4, 1
		if s.flag&8 != 0 {
			status = 2
		} else if s.percent == 100 {
			status = 5
		}
	}
	return fmt.Sprintf("%d,%d,%d,1,0,0,0,-1,-1", s.percent, status, plugged)
}
