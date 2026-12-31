// SPDX-License-Identifier: GPL-3.0-or-later

// iDroidPC-GPU.exe runs the iOS that iDroidPC.exe prepared in an emulator that is a Windows
// program itself, so that the PC's GPU draws, through its Vulkan driver, into a window of the
// emulator's. It works on a copy of iOS's disk: iDroidPC.exe's own stays as it is.
package main

import (
	"archive/zip"
	"bufio"
	"bytes"
	_ "embed"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
)

const distro = "iDroidPC"

// payload.zip: the emulator, the Linux kernel and its files (scripts/build-pc-gpu.sh makes it).
//
//go:embed payload.zip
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

func inside(args ...string) *exec.Cmd {
	c := exec.Command("wsl.exe", append([]string{"-d", distro, "-u", "root", "-e"}, args...)...)
	c.Env = append(os.Environ(), "WSL_UTF8=1")
	return c
}

func unpack(dir string) error {
	z, err := zip.NewReader(bytes.NewReader(payload), int64(len(payload)))
	if err != nil {
		return err
	}
	for _, f := range z.File {
		to := filepath.Join(dir, filepath.Base(f.Name))
		if i, err := os.Stat(to); err == nil && uint64(i.Size()) == f.UncompressedSize64 && i.ModTime().Unix() == f.Modified.Unix() {
			continue
		}
		r, err := f.Open()
		if err != nil {
			return err
		}
		b, err := io.ReadAll(r)
		r.Close()
		if err == nil {
			err = os.WriteFile(to, b, 0o755)
		}
		if err == nil {
			err = os.Chtimes(to, f.Modified, f.Modified)
		}
		if err != nil {
			return err
		}
		// A frozen iOS wakes in the emulator it was frozen in, and in no other.
		os.Remove(filepath.Join(dir, "ram"))
	}
	return nil
}

const copyDisk = `set -e
cd /opt/idroid
[ -f ios.img ] || { echo "iOS is not on this PC yet: open iDroidPC.exe first, until the lock screen shows."; exit 1; }
pgrep -x qemu-system-aar > /dev/null && { echo "iOS is open in iDroidPC.exe: press Enter in its black window, wait until it is closed, then open this again."; exit 1; }
command -v qemu-img > /dev/null || { export DEBIAN_FRONTEND=noninteractive; apt-get update -qq; apt-get install -y -qq --no-install-recommends qemu-utils > apt.log 2>&1 || { tail -3 apt.log; exit 1; }; }
to=$(wslpath -u "$1")
qemu-img convert -p -T none -t writeback -f raw -O qcow2 -o cluster_size=65536 ios.img "$to"
`

func ensureDisk(dir string) error {
	disk := filepath.Join(dir, "ios.qcow2")
	if _, err := os.Stat(disk); err == nil {
		return nil
	}
	if free, err := freeBytes(dir); err == nil && free < 30<<30 {
		return fmt.Errorf("not enough space: %d GB free, 30 GB needed", free>>30)
	}
	fmt.Println("Copying iOS for the GPU version (about 14 GB, once). The iOS you have stays as it is...")
	part := disk + ".part"
	os.Remove(part)
	c := inside("bash", "-c", copyDisk, "copy", part)
	c.Stdout, c.Stderr = os.Stdout, os.Stderr
	if err := c.Run(); err != nil {
		return errors.New("iOS was not copied")
	}
	fmt.Println()
	return os.Rename(part, disk)
}

type monitor struct {
	sync.Mutex
	c *os.File
	r *bufio.Reader
}

// The emulator makes a pipe and waits for its other end before it goes on to the next.
func dial(name string, ended chan error) (*os.File, error) {
	for end := time.Now().Add(60 * time.Second); ; time.Sleep(100 * time.Millisecond) {
		f, err := os.OpenFile(`\\.\pipe\`+name, os.O_RDWR, 0)
		if err == nil || time.Now().After(end) {
			return f, err
		}
		select {
		case e := <-ended:
			ended <- e
			return nil, errors.New("the emulator did not start")
		default:
		}
	}
}

func (m *monitor) do(name string, args map[string]any) (map[string]any, error) {
	b, err := m.ask(name, args)
	if err != nil {
		return nil, err
	}
	v := map[string]any{}
	json.Unmarshal(b, &v)
	return v, nil
}

func (m *monitor) ask(name string, args map[string]any) (json.RawMessage, error) {
	m.Lock()
	defer m.Unlock()
	q := map[string]any{"execute": name}
	if args != nil {
		q["arguments"] = args
	}
	b, _ := json.Marshal(q)
	if _, err := m.c.Write(append(b, '\n')); err != nil {
		return nil, err
	}
	for {
		l, err := m.r.ReadBytes('\n')
		if err != nil {
			return nil, err
		}
		var a struct {
			Return json.RawMessage
			Error  *struct{ Desc string }
		}
		if json.Unmarshal(l, &a) != nil {
			continue
		}
		if a.Error != nil {
			return nil, errors.New(a.Error.Desc)
		}
		if a.Return != nil {
			return a.Return, nil
		}
	}
}

func (m *monitor) migrated() error {
	for end := time.Now().Add(10 * time.Minute); time.Now().Before(end); time.Sleep(200 * time.Millisecond) {
		v, err := m.do("query-migrate", nil)
		if err != nil {
			return err
		}
		switch v["status"] {
		case "completed":
			return nil
		case "failed", "cancelled":
			return fmt.Errorf("%v", v["error-desc"])
		}
	}
	return errors.New("it took too long")
}

type machine struct {
	dir   string
	cmd   *exec.Cmd
	mon   *monitor
	ctl   *os.File
	ended chan error
}

func (v *machine) path(n string) string { return filepath.Join(v.dir, n) }

func (v *machine) start(memory int, wake bool) error {
	mon, ctl := fmt.Sprintf("idroid-mon-%d", os.Getpid()), fmt.Sprintf("idroid-ctl-%d", os.Getpid())
	cpus := min(max(runtime.NumCPU()/2, 4), 8)
	rate := bootClock
	if wake {
		rate = 1
	}
	args := []string{"-M", fmt.Sprintf("virt,clock-divisor=%d", rate), "-cpu", "max,pauth-null=on,sve=off,sme=off,cntfrq=24000000",
		"-accel", "tcg,thread=multi,tb-size=1024", "-smp", fmt.Sprint(cpus), "-m", fmt.Sprint(memory),
		"-name", "iOS 16", "-display", "none", "-monitor", "none", "-serial", "stdio", "-no-reboot",
		"-chardev", "pipe,id=m,path=" + mon, "-chardev", "pipe,id=c,path=" + ctl, "-mon", "chardev=m,mode=control", "-kernel", "Image.gz", "-initrd", "initrd.gz",
		"-append", fmt.Sprintf("console=ttyAMA0 quiet mitigations=off panic=1 pci=resource_alignment=14@pci:1234:5247 now=%d hz=60 battery=%s", time.Now().Unix(), battery()),
		"-drive", "file=ios.qcow2,format=qcow2,if=none,id=a,cache=writeback,discard=unmap", "-device", "virtio-blk-pci,drive=a",
		"-device", "virtio-serial-pci", "-device", "virtconsole,chardev=c",
		"-device", "virtio-tablet-pci", "-device", "virtio-keyboard-pci",
		"-netdev", "user,id=n", "-device", "virtio-net-pci,netdev=n,romfile=",
		"-device", "reims-graphics-pci,id=gpu,resolution=1170x2532"}
	if wake {
		args = append(args, "-incoming", "defer")
	}
	v.cmd = exec.Command(v.path("qemu-system-aarch64.exe"), args...)
	v.cmd.Dir = v.dir
	// The guest's kernel has pages of 16 KiB (scripts/build-pc-linux.sh), as iOS has: an entry of the
	// emulator's translation cache covers one, and pci= above gives the GPU's registers one of their own.
	v.cmd.Env = append(os.Environ(), "IDROID_PAGE_BITS=14")
	log, err := os.Create(v.path("emulator.log"))
	if err != nil {
		return err
	}
	v.cmd.Stderr = log
	out, err := v.cmd.StdoutPipe()
	if err != nil {
		return err
	}
	if err := v.cmd.Start(); err != nil {
		return err
	}
	v.ended = make(chan error, 1)
	go func() {
		con, _ := os.Create(v.path("console.log"))
		s := bufio.NewScanner(out)
		s.Buffer(nil, 1<<20)
		for s.Scan() {
			l := strings.TrimRight(s.Text(), "\r")
			fmt.Fprintln(con, l)
			if strings.HasPrefix(l, "PC: ") {
				fmt.Println(l)
			}
		}
		con.Close()
		v.ended <- v.cmd.Wait()
		log.Close()
	}()
	c, err := dial(mon, v.ended)
	if err != nil {
		return err
	}
	if v.ctl, err = dial(ctl, v.ended); err != nil {
		return err
	}
	v.mon = &monitor{c: c, r: bufio.NewReader(c)}
	v.mon.r.ReadBytes('\n')
	_, err = v.mon.do("qmp_capabilities", nil)
	return err
}

// bootClock is how many times slower than the PC's clock iOS's goes while it starts. iOS ends a
// widget, or the wallpaper's poster, that does not start in the seconds an iPhone needs, and an
// emulated processor needs several times those: at the PC's rate they were ended and started over
// for as long as the start lasted, and the wallpaper stayed black.
const bootClock = 4

// clock has iOS's clock go at the PC's rate from now on, and has it show the time.
func (v *machine) clock() error {
	if _, err := v.mon.do("qom-set", map[string]any{"path": "/machine", "property": "clock-divisor", "value": 1}); err != nil {
		return err
	}
	return v.tell(fmt.Sprintf("now %d", time.Now().Unix()))
}

// settle waits for the start to be over, and then sets the clock: when the wallpaper, the last of
// the lock screen, has been drawn for a while or the person uses iOS, when the processors had
// little to do twice in a row, or after bootLimit. It says how far the start is, in the PC's time.
const bootLimit = 20 * time.Minute

// drawnFor is that while, in iOS's seconds, which are bootClock of the PC's.
const drawnFor = 30

func (v *machine) settle(began time.Time) {
	quiet, seen := 0, ""
	for quiet < 2 && time.Since(began) < bootLimit {
		time.Sleep(3 * time.Second)
		s := lastStatus(v.path("console.log"))
		if s.wallpaper > 0 && (s.touched || s.wallpaper >= drawnFor) {
			break
		}
		if s.line == "" || s.line == seen {
			continue
		}
		seen = s.line
		fmt.Printf("  %d s: %d services of iOS run\n", int(time.Since(began).Seconds()), s.services)
		if s.services >= 60 && s.busy < 75 {
			quiet++
		} else {
			quiet = 0
		}
	}
	if err := v.clock(); err != nil {
		fmt.Println("iOS's clock could not be set:", err)
		return
	}
	fmt.Printf("iOS has started: %d s.\n", int(time.Since(began).Seconds()))
}

type status struct {
	line                                string
	up, services, apps, busy, wallpaper int
	touched                             bool
}

// lastStatus is the last whole line about the start that tools/pc/vm/init wrote.
func lastStatus(path string) (last status) {
	b, _ := os.ReadFile(path)
	b = b[:bytes.LastIndexByte(b, '\n')+1]
	for _, l := range strings.Split(string(b), "\n") {
		last.touched = last.touched || strings.Contains(l, "PC: touched")
		s := status{touched: last.touched}
		i := strings.Index(l, "PC: up ")
		if i < 0 {
			continue
		}
		if n, _ := fmt.Sscanf(l[i:], "PC: up %d s, %d services, %d apps registered, busy %d, wallpaper %d", &s.up, &s.services, &s.apps, &s.busy, &s.wallpaper); n == 5 {
			s.line = l
			last = s
		}
	}
	return last
}

// The guest's own small command line (tools/pc/vm/init).
func (v *machine) tell(line string) error {
	_, err := v.ctl.WriteString(line + "\n")
	return err
}

func (v *machine) wake() error {
	if _, err := v.mon.do("migrate-incoming", map[string]any{"uri": "file:ram"}); err != nil {
		return err
	}
	if err := v.mon.migrated(); err != nil {
		return err
	}
	// From here on the disk changes, and the frozen state goes with it no longer.
	if err := os.Rename(v.path("ram"), v.path("ram.used")); err != nil {
		return err
	}
	if _, err := v.mon.do("cont", nil); err != nil {
		os.Rename(v.path("ram.used"), v.path("ram"))
		return err
	}
	os.Remove(v.path("ram.used"))
	return v.tell(fmt.Sprintf("now %d", time.Now().Unix()))
}

// Whether this PC's graphics driver can give a frozen iOS its graphics memory back: the GPU's
// library knows. What iOS holds now is asked again as it is frozen.
func (v *machine) freezes() bool {
	b, err := v.mon.ask("qom-get", map[string]any{"path": "/machine/peripheral/gpu", "property": "snapshot-refusal"})
	var why string
	return err == nil && json.Unmarshal(b, &why) == nil && !strings.Contains(why, "can't be suspended on this computer")
}

func (v *machine) freeze(memory int) error {
	if free, err := freeBytes(v.dir); err == nil && free < uint64(memory+3072)<<20 {
		return errors.New("not enough free space")
	}
	if _, err := v.mon.do("stop", nil); err != nil {
		return err
	}
	_, err := v.mon.do("migrate-set-parameters", map[string]any{"max-bandwidth": int64(1) << 40})
	if err == nil {
		_, err = v.mon.do("migrate", map[string]any{"uri": "file:ram.part"})
	}
	if err == nil {
		err = v.mon.migrated()
	}
	if err != nil {
		v.mon.do("migrate_cancel", nil)
		v.mon.do("cont", nil)
		os.Remove(v.path("ram.part"))
		return err
	}
	v.mon.do("quit", nil)
	<-v.ended
	os.WriteFile(v.path("memory"), []byte(fmt.Sprint(memory)), 0o644)
	return os.Rename(v.path("ram.part"), v.path("ram"))
}

func (v *machine) off() {
	fmt.Println("Shutting the iPhone down...")
	v.tell("stop")
	select {
	case <-v.ended:
	case <-time.After(90 * time.Second):
		v.cmd.Process.Kill()
		<-v.ended
	}
}

func (v *machine) tail(name string, n int) {
	b, _ := os.ReadFile(v.path(name))
	l := strings.Split(strings.TrimSpace(string(b)), "\n")
	fmt.Println(strings.Join(l[max(0, len(l)-n):], "\n"))
}

func run() error {
	base := os.Getenv("LOCALAPPDATA")
	if base == "" {
		return errors.New("this program is for Windows")
	}
	v := &machine{dir: filepath.Join(base, distro, "gpu")}
	if err := os.MkdirAll(v.dir, 0o755); err != nil {
		return err
	}
	if err := unpack(v.dir); err != nil {
		return fmt.Errorf("the emulator's files: %w (is it still open?)", err)
	}
	if err := ensureDisk(v.dir); err != nil {
		return err
	}
	// The memory that Linux held for iDroidPC.exe goes back to Windows.
	exec.Command("wsl.exe", "--terminate", distro).Run()
	os.Remove(v.path("ram.used"))
	memory := 6144
	if m := freeMemory(); m > 0 && m < 9<<30 {
		memory = 4608
	}
	_, err := os.Stat(v.path("ram"))
	wake := err == nil
	if wake {
		b, _ := os.ReadFile(v.path("memory"))
		fmt.Sscan(string(b), &memory)
		fmt.Println("Waking iOS...")
	}
	if err = v.start(memory, wake); err == nil && wake {
		if err = v.wake(); err != nil {
			if _, e := os.Stat(v.path("ram")); e != nil {
				return fmt.Errorf("iOS did not wake: %w", err)
			}
			fmt.Printf("It could not be woken (%v): it starts from the beginning.\n", err)
			v.cmd.Process.Kill()
			<-v.ended
			os.Remove(v.path("ram"))
			wake = false
			err = v.start(memory, false)
		}
	}
	if err != nil {
		v.tail("emulator.log", 5)
		return err
	}
	fmt.Println("\niOS shows in a window of its own, once it draws. A start from the beginning is slow.")
	if !wake {
		go v.settle(time.Now())
	}
	fmt.Println("Mouse: a finger. F1: home, F2: side button, F3 and F4: volume.")
	freezes := v.freezes()
	if freezes {
		fmt.Println("PRESS ENTER HERE to close iOS as it is; type off, then Enter, to shut it down.")
	} else {
		fmt.Println("PRESS ENTER HERE to shut iOS down. (This PC's graphics driver cannot freeze it.)")
	}
	go func() {
		for last := ""; ; time.Sleep(30 * time.Second) {
			if b := battery(); b != "" && b != last && v.tell("battery "+b) == nil {
				last = b
			}
		}
	}()
	enter := make(chan string, 1)
	go func() { l, _ := readLine(); enter <- strings.TrimSpace(l) }()
	select {
	case err := <-v.ended:
		if err != nil {
			v.tail("emulator.log", 5)
		}
		return errors.New("iOS has ended")
	case l := <-enter:
		if freezes && !strings.EqualFold(l, "off") {
			fmt.Println("Freezing iOS to the disk...")
			err := v.freeze(memory)
			if err == nil {
				fmt.Println("iOS is closed.")
				return nil
			}
			fmt.Println("It cannot be frozen:", err)
		}
		v.off()
		fmt.Println("iOS is closed.")
		return nil
	}
}

func main() {
	fmt.Println("iDroid for PC - iOS 16.6.1 - GPU version - EXPERIMENTAL")
	fmt.Println()
	if err := run(); err != nil {
		fmt.Println("\n" + err.Error())
		fmt.Println("Press Enter to close.")
		readLine()
		os.Exit(1)
	}
}
