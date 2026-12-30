// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"bytes"
	"fmt"
	"os"
	"path/filepath"
)

const batteryUI16 = "System/Library/PreferenceBundles/BatteryUsageUI.bundle/BatteryUsageUI"

// iOS 16.6.1's Battery Health page (20G81) waits until it knows who manages the battery's peak
// power: CPMS, which looks for the iPhone's power chip (ApplePPM), or else a state that
// thermalmonitord tells. Here nobody tells it, and the page waited for ever. The page alone now
// takes the iPhone 14's own answer, CPMS (+deviceSupportsCPMS: mov w0, #1; ret), for which it
// shows Apple's general text and no finding about this battery. Everybody else who asks
// CPMSAgent still hears that it is not there.
var batteryUI16CPMS = []insnPatch{
	{0xd503201f, 0x52800020, []int{0x29100}},
	{0x583690a0, 0xd65f03c0, []int{0x29104}},
}

// patchBatteryUI16 changes the page of that build, and leaves another as it is.
func patchBatteryUI16(root string) error {
	path := filepath.Join(root, batteryUI16)
	b, err := os.ReadFile(path)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return err
	}
	if len(b) < 0x2a000 || le.Uint32(b) != 0xfeedfacf {
		return nil
	}
	before := bytes.Clone(b)
	var at []int
	for _, p := range batteryUI16CPMS {
		for _, o := range p.at {
			if insn := le.Uint32(b[o:]); insn != p.stock && insn != p.changed {
				return fmt.Errorf("another BatteryUsageUI: %#x at %#x", insn, o)
			}
			le.PutUint32(b[o:], p.changed)
			at = append(at, o)
		}
	}
	if bytes.Equal(b, before) {
		return nil
	}
	if err = resignPages(b, at...); err != nil {
		return err
	}
	if err = writeFileAtomic(path, b); err != nil {
		return err
	}
	return os.Chmod(path, 0755)
}
