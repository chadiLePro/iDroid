// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"bytes"
	"os"
	"path/filepath"
	"testing"
)

func TestBatteryUI16(t *testing.T) {
	root := t.TempDir()
	if err := patchBatteryUI16(root); err != nil { // no page
		t.Fatal(err)
	}
	stock := makeSignedMachO(0x40000, 0x30000)
	for _, p := range batteryUI16CPMS {
		le.PutUint32(stock[p.at[0]:], p.stock)
	}
	if err := resignPages(stock, 0x29100); err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(root, batteryUI16)
	if err := os.MkdirAll(filepath.Dir(path), 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, stock, 0755); err != nil {
		t.Fatal(err)
	}
	want := bytes.Clone(stock)
	for _, p := range batteryUI16CPMS {
		le.PutUint32(want[p.at[0]:], p.changed)
	}
	if err := resignPages(want, 0x29100); err != nil {
		t.Fatal(err)
	}
	for range 2 { // the second finds nothing to do
		if err := patchBatteryUI16(root); err != nil {
			t.Fatal(err)
		}
		if b, _ := os.ReadFile(path); !bytes.Equal(b, want) || bytes.Equal(b, stock) {
			t.Fatal("wrong page code")
		}
	}
	other := bytes.Clone(stock)
	le.PutUint32(other[0x29100:], 0)
	if err := os.WriteFile(path, other, 0755); err != nil {
		t.Fatal(err)
	}
	if err := patchBatteryUI16(root); err == nil {
		t.Fatal("another page accepted")
	}
	if b, _ := os.ReadFile(path); !bytes.Equal(b, other) {
		t.Fatal("another page changed")
	}
}
