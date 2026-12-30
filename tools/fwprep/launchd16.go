// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
	"fmt"
	"os"
	"path/filepath"
)

// launchd gives an extension five seconds to check in ("Extension is hanging on launch.
// Killing."), and an emulated processor needs more: the lock screen's wallpaper and the widgets
// were ended and started over for as long as iOS ran, a hundred times in seven minutes, and the
// picture and the touches waited for it. In iOS 16.6.1's (20G81) the branch to that becomes
// the case beside it, "service is being debugged, not timing out launch".
const (
	launchd16At   = 0x25D20
	launchd16Insn = 0x540001A0 // b.eq (the kill), after tst w8, #0xc
	launchd16Test = 0x721E051F
)

func patchLaunchd16(root string) error {
	path := filepath.Join(root, "sbin/launchd")
	b, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	if len(b) < launchd16At+4 || le.Uint32(b) != 0xfeedfacf || le.Uint32(b[launchd16At-4:]) != launchd16Test ||
		le.Uint32(b[launchd16At:]) != launchd16Insn {
		return nil // another iOS's, or done
	}
	le.PutUint32(b[launchd16At:], insnNop)
	if err := resignPages(b, launchd16At); err != nil {
		return fmt.Errorf("%s: %w", path, err)
	}
	st, err := os.Stat(path)
	if err != nil {
		return err
	}
	return writeFileAtomicMode(path, b, st.Mode().Perm())
}
