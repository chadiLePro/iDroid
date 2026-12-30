//go:build windows

package main

import (
	"os"
	"path/filepath"
	"testing"
)

func TestLastStatus(t *testing.T) {
	p := filepath.Join(t.TempDir(), "console.log")
	const whole = "PC: starting iOS\r\nPC: up 15 s, 3 services, 0 apps registered, busy 310\r\n[   12.3] PC: up 30 s, 64 services, 7 apps registered, busy 42\r\n"
	for _, c := range []struct {
		text               string
		up, services, busy int
	}{{"", 0, 0, 0}, {whole, 30, 64, 42}, {whole + "PC: up 45 s, 70 services, 7 apps registered, busy 1", 30, 64, 42}} {
		if err := os.WriteFile(p, []byte(c.text), 0o644); err != nil {
			t.Fatal(err)
		}
		if s := lastStatus(p); s.up != c.up || s.services != c.services || s.busy != c.busy {
			t.Errorf("%q: %+v", c.text, s)
		}
	}
}
