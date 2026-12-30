// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"bytes"
	"encoding/hex"
	"fmt"
	"os"
	"path/filepath"
)

// iOS 16's CMCapture sets VideoOutputHandlers once per output, each time with that output
// alone (_mscsn_setStreamOutputBufferHandler), where the later ones set all at once. The guest
// provider (guest/camera/provider.m) keeps the last value of a property, so the preview or the
// still output had lost its handler when the stream started and start_stream refused (-12780).
//
// Its property store goes through this code, in the padding after the load commands: a
// VideoOutputHandlers dictionary is merged into the one already there, and every other
// property is stored as before.
const (
	camera16MergeAt   = 0x3000
	camera16StoreAt   = 0x583c // bl _objc_msgSend, of state->properties[k] = v in set()
	camera16StoreInsn = 0x94001213
)

var camera16Merge, _ = hex.DecodeString("" +
	"7f2303d5ff8304d1fd7b11a9fd430491f85f10a9f6570fa9f44f0ea9f30300aaf40301aaf50302aaf60303aa" +
	"e00303aa1f2003d5e1b10410d81a009400060034680000b001d540f9e00313aae20316aa0e1c0094400500b4" +
	"680000b001f140f90a1c0094c00400b4f70300aaff7f00a9ff7f01a9ff7f02a9ff7f03a9680000b001d940f9" +
	"e00315aae2030091e303019104028052fd1b0094f80300aae80740f9e86300f9d80100b4180700d1680000b0" +
	"01d540f9e96340f9227978f8e00315aaf21b0094e20300aae96340f9217978f8e00317aaad1a0094f3ffff17" +
	"e00313aae10314aae20317aae30316aae71b0094e00317aab91a009406000014e00313aae10314aae20315aa" +
	"e30316aadf1b0094f44f4ea9f6574fa9f85f50a9fd7b51a9ff830491ff0f5fd6")

// patchCamera16Module returns the provider for iOS 16. A provider built otherwise (the offsets
// are of the one the app carries) comes back as it is, with false.
func patchCamera16Module(module []byte) ([]byte, bool, error) {
	end := camera16MergeAt + len(camera16Merge)
	if len(module) < camera16StoreAt+4 || le.Uint32(module) != 0xfeedfacf ||
		le.Uint32(module[camera16StoreAt:]) != camera16StoreInsn ||
		32+int(le.Uint32(module[20:])) > camera16MergeAt ||
		!bytes.Equal(module[camera16MergeAt:end], make([]byte, len(camera16Merge))) {
		return module, false, nil
	}
	b := bytes.Clone(module)
	copy(b[camera16MergeAt:], camera16Merge)
	distance := (camera16MergeAt - camera16StoreAt) / 4
	le.PutUint32(b[camera16StoreAt:], 0x94000000|uint32(distance)&0x3ffffff)
	return b, true, resignPages(b, camera16MergeAt, end-1, camera16StoreAt)
}

// resignPages hashes the pages of a thin Mach-O at the offsets again.
func resignPages(b []byte, offsets ...int) error {
	at, count := 32, int(le.Uint32(b[16:]))
	for range count {
		if at+16 > len(b) {
			break
		}
		size := int(le.Uint32(b[at+4:]))
		if le.Uint32(b[at:]) == lcCodeSignature {
			off, length := int(le.Uint32(b[at+8:])), int(le.Uint32(b[at+12:]))
			if off < 0 || length < 0 || off+length > len(b) {
				break
			}
			for _, changed := range offsets {
				if err := resign(b, b[off:off+length], changed, nil); err != nil {
					return err
				}
			}
			return nil
		}
		if size < 8 {
			break
		}
		at += size
	}
	return fmt.Errorf("no signature")
}

const virtualAudioPlugin = "Library/Audio/Plug-Ins/HAL/VirtualAudio.plugin/VirtualAudio"

type insnPatch struct {
	stock, changed uint32
	at             []int
}

// iOS 16.6.1's VirtualAudio (20G81) gives the speaker a route only with one for each of the
// phone's other virtual devices that it calls mandatory. One of those, "Hawking" (type 11),
// listens to an input of the always-on processor that is not here: so no route had the speaker,
// playback went to Null_Device, and recording failed ("nort"). Where a device cannot be built,
// that one now counts as an optional device does: it is left out. The code goes over the start of
// a log call for a verbosity that is never set (0x8d888 to 0x8da84):
//
//	ldr w9, [x8, #0x38]; ldr w8, [x8, #4]; cmp w9, #1; ccmp w8, #11, #4, ne
//	b.ne 0x8db6c (the route fails); b 0x8da84 (go on without it)
var virtualAudio16Routes = []insnPatch{
	{0xb9403908, 0xb9403909, []int{0x8d87c}},
	{0x7100051f, 0xb9400508, []int{0x8d880}},
	{0x54001741, 0x7100053f, []int{0x8d884}},
	{0x38bfc388, 0x7a4b1904, []int{0x8d888}},
	{0x36003d08, 0x54001701, []int{0x8d88c}},
	{0xf947d748, 0x1400007d, []int{0x8d890}},
	// Whether a route became active, and which device is off, logged at the default level.
	{0x7100193f, 0x7100013f, []int{0x8d67c, 0x8d76c}},
	{0x52800041, 0x52800001, []int{0x8d69c, 0x8d78c}},
	{0x52800042, 0x52800002, []int{0x8d718, 0x8d838}},
}

// What earlier builds changed as well, always put back: a build that made every device optional
// (0x8d884) did not start, and the rest only logged.
var virtualAudio16Earlier = []insnPatch{
	{0x54001741, insnNop, []int{0x8d884}},
	{0x7100193f, 0x7100013f, []int{0x8d8c0}},
	{0x52800041, 0x52800001, []int{0x8d8e0}},
	{0x52800042, 0x52800002, []int{0x8da68}},
	{0x7100193f, 0x7100013f, []int{0x1edce0, 0x1ee4fc, 0x1ee7b0, 0x1eeb68, 0x1ef3cc, 0x1ef5d4, 0x1efd68, 0x1efe9c, 0x1eff4c, 0x1efffc, 0x1f00ac}},
	{0x52800041, 0x52800001, []int{0x1edd00, 0x1ee51c, 0x1ee7d0, 0x1eeb88, 0x1ef3ec, 0x1ef5f4, 0x1ef964, 0x1efd88, 0x1efebc, 0x1eff6c, 0x1f001c, 0x1f00cc, 0x1f3324, 0x1f3780, 0x1f3c98, 0x1f4038, 0x1f4468}},
	{0x52800042, 0x52800002, []int{0x1ede34, 0x1ee680, 0x1ee878, 0x1eec24, 0x1ef464, 0x1ef684, 0x1efa28, 0x1efde4, 0x1f011c, 0x1f33cc, 0x1f37cc, 0x1f3d34, 0x1f40e0, 0x1f4510}},
	{0x528000a0, 0x52800060, []int{0x1ef930, 0x1f32f0, 0x1f374c, 0x1f3c64, 0x1f4004, 0x1f4434}},
}

// patchVirtualAudio16 makes the route changes, or with routes false puts the plugin's own code
// back. Another build of the plugin is left alone.
func patchVirtualAudio16(root string, routes bool) error {
	path := filepath.Join(root, virtualAudioPlugin)
	b, err := os.ReadFile(path)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return err
	}
	if len(b) < 0x200000 || le.Uint32(b) != 0xfeedfacf {
		return nil
	}
	before := bytes.Clone(b)
	for _, p := range virtualAudio16Earlier {
		for _, at := range p.at {
			if le.Uint32(b[at:]) == p.changed {
				le.PutUint32(b[at:], p.stock)
			}
		}
	}
	for _, p := range virtualAudio16Routes {
		for _, at := range p.at {
			if insn := le.Uint32(b[at:]); insn != p.stock && insn != p.changed {
				return fmt.Errorf("another VirtualAudio: %#x at %#x", insn, at)
			}
			if routes {
				le.PutUint32(b[at:], p.changed)
			} else {
				le.PutUint32(b[at:], p.stock)
			}
		}
	}
	var changed []int
	for at := 0; at < 0x200000; at += 4 {
		if le.Uint32(b[at:]) != le.Uint32(before[at:]) {
			changed = append(changed, at)
		}
	}
	if len(changed) == 0 {
		return nil
	}
	if err = resignPages(b, changed...); err != nil {
		return err
	}
	if err = writeFileAtomic(path, b); err != nil {
		return err
	}
	return os.Chmod(path, 0755)
}
