#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# iOS frozen to the disk and woken again: the emulator's own saved state (state/ram), which goes
# with ios.img exactly as it was then. So a state is used once: `wake` puts it out of the way
# before the machine runs, as from then on the disk is another.
#   vmctl.py freeze   stop the machine, write its state, end it (0: frozen)
#   vmctl.py wake     load the state into a machine started with -incoming defer (0: running)
import json, os, socket, sys, time

DIR = "/opt/idroid"
RAM, PART, USED = (f"{DIR}/state/{n}" for n in ("ram", "ram.part", "ram.used"))


class Qmp:
    def __init__(self, wait):
        end = time.time() + wait
        while True:
            self.s = socket.socket(socket.AF_UNIX)
            try:
                self.s.connect(f"{DIR}/qmp.sock")
                break
            except OSError:
                self.s.close()
                if time.time() > end:
                    raise
                time.sleep(0.2)
        self.s.settimeout(60)
        self.f = self.s.makefile("r")
        self.f.readline()
        self("qmp_capabilities")

    def __call__(self, name, **args):
        self.s.sendall(json.dumps({"execute": name, "arguments": args}).encode() + b"\n")
        while True:
            line = self.f.readline()
            if not line:
                raise RuntimeError("the emulator ended")
            m = json.loads(line)
            if "error" in m:
                raise RuntimeError(m["error"]["desc"])
            if "return" in m:
                return m["return"]

    def finish(self, seconds):
        end, told = time.time() + seconds, 0
        while time.time() < end:
            q = self("query-migrate")
            if q.get("status") == "completed":
                return
            if q.get("status") in ("failed", "cancelled"):
                raise RuntimeError(q.get("error-desc", "the state could not be moved"))
            if time.time() - told > 10 and "ram" in q:
                told = time.time()
                print(f"      {q['ram']['transferred'] >> 20} MB", flush=True)
            time.sleep(0.2)
        raise RuntimeError("it took too long")


def freeze():
    q = Qmp(5)
    if q("query-status")["status"] != "running":
        raise RuntimeError("iOS is not running")
    free = os.statvfs(DIR)
    if free.f_bavail * free.f_frsize < q("query-memory-size-summary")["base-memory"] + (1 << 30):
        raise RuntimeError("not enough free space")
    os.makedirs(f"{DIR}/state", exist_ok=True)
    q("stop")
    try:
        q("migrate-set-parameters", **{"max-bandwidth": 1 << 40})
        q("migrate", uri=f"file:{PART}")
        q.finish(900)
        fd = os.open(PART, os.O_RDWR)
        os.fsync(fd)
        os.close(fd)
    except Exception:
        # The disk and the memory are as they were: iOS goes on, and can be closed the other way.
        try:
            q("migrate_cancel")
        except Exception:
            pass
        q("cont")
        if os.path.exists(PART):
            os.remove(PART)
        raise
    # The machine ends before its state counts: no state is ever kept beside a disk still in use.
    try:
        q("quit")
        q.f.read()
    except Exception:
        pass
    os.replace(f"{DIR}/state/machine.now", f"{DIR}/state/machine")
    os.replace(PART, RAM)


def wake():
    q = Qmp(20)
    q("migrate-incoming", uri=f"file:{RAM}")
    q.finish(600)
    os.replace(RAM, USED)
    os.sync()
    try:
        q("cont")
    except Exception:
        # It did not run (the disk is in use, say): the state still goes with the disk.
        os.replace(USED, RAM)
        raise
    os.remove(USED)
    s = socket.socket(socket.AF_UNIX)
    s.settimeout(5)
    s.connect(f"{DIR}/ctl.sock")
    s.sendall(f"now {int(time.time())}\n".encode())
    s.close()


try:
    {"freeze": freeze, "wake": wake}[sys.argv[1]]()
except Exception as e:
    print(f"{sys.argv[1]}: {e}")
    sys.exit(1)
