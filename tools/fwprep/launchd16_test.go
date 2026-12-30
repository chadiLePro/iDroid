package main

import (
	"bytes"
	"os"
	"path/filepath"
	"testing"
)

func TestPatchLaunchd16LeavesOthers(t *testing.T) {
	root := t.TempDir()
	path := filepath.Join(root, "sbin/launchd")
	if err := patchLaunchd16(root); err == nil {
		t.Error("no launchd: no error")
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatal(err)
	}
	file := make([]byte, launchd16At+64)
	le.PutUint32(file, 0xfeedfacf)
	le.PutUint32(file[launchd16At:], launchd16Insn)
	check := func(name string, wantErr bool) {
		if err := os.WriteFile(path, file, 0o755); err != nil {
			t.Fatal(err)
		}
		if err := patchLaunchd16(root); (err != nil) != wantErr {
			t.Errorf("%s: %v", name, err)
		}
		if got, _ := os.ReadFile(path); !bytes.Equal(got, file) {
			t.Errorf("%s: the file changed", name)
		}
	}
	check("another iOS's", false)
	le.PutUint32(file[launchd16At-4:], launchd16Test)
	check("no signature", true)
}

// IDROID_LAUNCHD16 names the launchd of an iOS 16.6.1 firmware.
func TestPatchLaunchd16Real(t *testing.T) {
	stock, err := os.ReadFile(os.Getenv("IDROID_LAUNCHD16"))
	if err != nil {
		t.Skip("needs IDROID_LAUNCHD16")
	}
	root := t.TempDir()
	path := filepath.Join(root, "sbin/launchd")
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, stock, 0o755); err != nil {
		t.Fatal(err)
	}
	for range 2 {
		if err := patchLaunchd16(root); err != nil {
			t.Fatal(err)
		}
		got, _ := os.ReadFile(path)
		if le.Uint32(got[launchd16At:]) != insnNop {
			t.Fatal("not patched")
		}
		n := 0
		for i := range stock {
			if stock[i] != got[i] {
				n++
			}
		}
		if len(got) != len(stock) || n > 4+2*32 {
			t.Fatalf("%d bytes differ", n)
		}
		if st, _ := os.Stat(path); st.Mode().Perm() != 0o755 {
			t.Fatal(st.Mode())
		}
	}
}
