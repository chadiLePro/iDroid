// SPDX-License-Identifier: GPL-3.0-or-later

// iDroidPC.exe runs iDroid's iOS 16 on a Windows PC whose processor is not an ARM one, in an
// emulated arm64 machine. Everything lives in a WSL system of its own, "iDroidPC": no other
// one is touched, and `iDroidPC.exe --uninstall` removes it with all that is in it.
package main

import (
	"bufio"
	"bytes"
	"crypto/sha256"
	_ "embed"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

const (
	distro    = "iDroidPC"
	page      = "http://127.0.0.1:8016/"
	rootfsURL = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-amd64.tar.gz"
	rootfsSum = "e77b6f10c2590cef872b33ee9f635a0e3fd1f57fb074c0e52b5c7f56147a0c86"
	needBytes = 45 << 30
)

// payload.tar.gz: what goes to /opt/idroid (scripts/build-pc.sh makes it).
//
//go:embed payload.tar.gz
var payload []byte

var in = bufio.NewReader(os.Stdin)

// readLine ends at a carriage return too: wsl.exe can leave the console in a mode where Enter
// gives nothing else, and that has no echo and no line editing.
func readLine() (string, error) {
	var l []byte
	for {
		b, err := in.ReadByte()
		if err != nil || b == '\n' || b == '\r' {
			return string(l), err
		}
		if (b == 8 || b == 127) && len(l) > 0 {
			l = l[:len(l)-1]
		} else if b >= ' ' && b != 127 {
			l = append(l, b)
		}
	}
}

func wsl(args ...string) *exec.Cmd {
	c := exec.Command("wsl.exe", args...)
	c.Env = append(os.Environ(), "WSL_UTF8=1")
	return c
}

func inside(args ...string) *exec.Cmd {
	return wsl(append([]string{"-d", distro, "-u", "root", "-e"}, args...)...)
}

func shown(c *exec.Cmd) error {
	c.Stdout, c.Stderr = os.Stdout, os.Stderr
	return c.Run()
}

// An old wsl.exe answers in UTF-16 whatever WSL_UTF8 says.
func text(b []byte) string { return strings.TrimSpace(strings.ReplaceAll(string(b), "\x00", "")) }

func hasDistro(list string) bool {
	for _, l := range strings.Fields(list) {
		if strings.EqualFold(l, distro) {
			return true
		}
	}
	return false
}

func fetch(url, sum, to string) error {
	r, err := http.Get(url)
	if err != nil {
		return err
	}
	defer r.Body.Close()
	if r.StatusCode != http.StatusOK {
		return fmt.Errorf("%s: %s", url, r.Status)
	}
	f, err := os.Create(to)
	if err != nil {
		return err
	}
	h := sha256.New()
	_, err = io.Copy(io.MultiWriter(f, h), r.Body)
	if e := f.Close(); err == nil {
		err = e
	}
	if err == nil && hex.EncodeToString(h.Sum(nil)) != sum {
		err = errors.New("the downloaded file is not the expected one")
	}
	if err != nil {
		os.Remove(to)
	}
	return err
}

func ensureWSL() error {
	if wsl("--status").Run() == nil {
		return nil
	}
	fmt.Println("Windows' Linux layer (WSL) is not installed. Windows will ask for permission to add it.")
	c := exec.Command("powershell.exe", "-NoProfile", "-Command",
		"$p = Start-Process wsl.exe -ArgumentList '--install','--no-distribution' -Verb RunAs -Wait -PassThru; exit $p.ExitCode")
	if err := shown(c); err != nil {
		return fmt.Errorf("WSL could not be installed (%v). Open PowerShell as administrator and run: wsl --install --no-distribution", err)
	}
	return errors.New("WSL is installed. RESTART YOUR PC, then open iDroidPC.exe again")
}

func ensureDistro(dir string) error {
	out, _ := wsl("--list", "--quiet").Output()
	if hasDistro(text(out)) {
		return nil
	}
	if free, err := freeBytes(dir); err == nil && free < needBytes {
		return fmt.Errorf("not enough space: %d GB free, 45 GB needed", free>>30)
	}
	fmt.Println("Creating a separate small Linux for iOS...")
	tar := filepath.Join(dir, "rootfs.tar.gz")
	if err := fetch(rootfsURL, rootfsSum, tar); err != nil {
		return fmt.Errorf("download of the base system: %w", err)
	}
	defer os.Remove(tar)
	if out, err := wsl("--import", distro, filepath.Join(dir, "disk"), tar, "--version", "2").CombinedOutput(); err != nil {
		return fmt.Errorf("%s\nIf this speaks of virtualization: turn on \"SVM Mode\" (AMD) in the PC's BIOS", text(out))
	}
	return nil
}

func ensurePayload() error {
	sum := sha256.Sum256(payload)
	stamp := hex.EncodeToString(sum[:])
	out, _ := inside("cat", "/opt/idroid/payload.sum").Output()
	if text(out) == stamp {
		return nil
	}
	c := inside("sh", "-c", "mkdir -p /opt/idroid && tar xzf - -C /opt/idroid && echo "+stamp+" > /opt/idroid/payload.sum")
	c.Stdin = bytes.NewReader(payload)
	if out, err := c.CombinedOutput(); err != nil {
		return fmt.Errorf("copying iDroid's files: %v %s", err, text(out))
	}
	return nil
}

func openWindow() {
	for i := 0; i < 60; i++ {
		if r, err := http.Get(page + "api/status"); err == nil {
			r.Body.Close()
			break
		}
		time.Sleep(time.Second)
	}
	if exec.Command("cmd", "/c", "start", "", "msedge", "--app="+page, "--window-size=480,980").Run() != nil {
		exec.Command("cmd", "/c", "start", "", page).Run()
	}
}

func run() error {
	base := os.Getenv("LOCALAPPDATA")
	if base == "" {
		return errors.New("this program is for Windows")
	}
	dir := filepath.Join(base, distro)
	if len(os.Args) > 1 && os.Args[1] == "--uninstall" {
		fmt.Printf("This deletes iOS on this PC and everything saved in it. Type yes to go on: ")
		if l, _ := readLine(); strings.TrimSpace(l) != "yes" {
			return errors.New("nothing was deleted")
		}
		if err := shown(wsl("--unregister", distro)); err != nil {
			return err
		}
		fmt.Println("Removed.")
		return nil
	}
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	if err := ensureWSL(); err != nil {
		return err
	}
	if err := ensureDistro(dir); err != nil {
		return err
	}
	if err := ensurePayload(); err != nil {
		return err
	}
	if err := shown(inside("bash", "/opt/idroid/setup.sh")); err != nil {
		return fmt.Errorf("preparing iOS did not finish (%v). Open iDroidPC.exe again to go on where it stopped", err)
	}
	// One left running by a window that was closed without Enter.
	shown(inside("bash", "/opt/idroid/stop.sh"))
	c := inside("bash", "/opt/idroid/run.sh")
	c.Stdout, c.Stderr = os.Stdout, os.Stderr
	if err := c.Start(); err != nil {
		return err
	}
	ended := make(chan error, 1)
	go func() { ended <- c.Wait() }()
	go openWindow()
	fmt.Println("\niOS is starting in a window of its own. The FIRST start is very slow: leave it on the Apple logo.")
	fmt.Println("PRESS ENTER HERE to close iOS: it is saved as it is, and opens again much faster next time.")
	fmt.Println("(Type off, then Enter, to shut the iPhone down instead.)")
	enter := make(chan string, 1)
	go func() { l, _ := readLine(); enter <- strings.TrimSpace(l) }()
	select {
	case err := <-ended:
		return err
	case l := <-enter:
		if strings.EqualFold(l, "off") {
			shown(inside("bash", "/opt/idroid/stop.sh", "off"))
		} else {
			shown(inside("bash", "/opt/idroid/stop.sh"))
		}
		<-ended
		fmt.Println("iOS is closed.")
		return nil
	}
}

func main() {
	fmt.Println("iDroid for PC - iOS 16.6.1 - EXPERIMENTAL")
	fmt.Println()
	if err := run(); err != nil {
		fmt.Println("\n" + err.Error())
		fmt.Println("Press Enter to close.")
		readLine()
		os.Exit(1)
	}
}
