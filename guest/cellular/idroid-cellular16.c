// SPDX-License-Identifier: GPL-3.0-or-later

// Shows the Android phone's SIM cards in iOS 16's status bar. idroid-cellular.m publishes them
// through SystemStatus, whose status bar iOS 16 does not have: there SpringBoard draws UIKit's
// StatusBarData, with the overrides +[UIStatusBarServer postStatusBarOverrideData:] gives it.
// This daemon sends SpringBoard that method's message itself, so UIKit is not loaded for it.
// SpringBoard takes it from a program with the entitlement
// com.apple.UIKit.status-bar-override-allow (cellular16-entitlements.plist).
//
// Freestanding: scripts/build-cellular16.sh builds it with any clang and ld64.lld, without a
// Mac or Apple's SDK. status_bar16.h is tested on the host (tests/host/cellular16test.c).
#include "status_bar16.h"

typedef uint32_t mach_port_t;
struct Message {
  uint32_t bits, size, remote, local, voucher, id;
  uint32_t descriptors;
  uint32_t address[2];  // unaligned, as MIG packs it
  uint8_t deallocate, copy, pad, type;
  uint32_t bytes;
  uint8_t ndr[8];
  uint32_t count;
};
_Static_assert(sizeof(struct Message) == 0x38, "postStatusBarOverrideData's message");

extern mach_port_t mach_task_self_, bootstrap_port;
extern int bootstrap_look_up(mach_port_t, const char*, mach_port_t*);
extern int mach_port_deallocate(mach_port_t, mach_port_t);
extern int mach_msg(struct Message*, int, uint32_t, uint32_t, mach_port_t, uint32_t, mach_port_t);
extern int sysctlbyname(const char*, void*, unsigned long*, void*, unsigned long);
extern int* __error(void);
extern unsigned sleep(unsigned);
extern long write(int, const void*, unsigned long);

enum { kSend = 1, kSendTimeout = 0x10, kEnoent = 2, kEintr = 4, kEagain = 35 };

static void say(const char* s) {
  unsigned long n = 0;
  while (s[n]) ++n;
  write(2, s, n);
}

static int post(mach_port_t port, const struct Overrides* o) {
  struct Message m = {.bits = 0x80000013, .size = sizeof m, .remote = port, .id = 0x80ed, .descriptors = 1,
                      .copy = 1, .type = 1, .bytes = sizeof *o, .ndr = {0, 0, 0, 0, 1, 0, 0, 0}, .count = sizeof *o};
  const uint64_t at = (uint64_t)(uintptr_t)o;
  m.address[0] = (uint32_t)at;
  m.address[1] = (uint32_t)(at >> 32);
  return mach_msg(&m, kSend | kSendTimeout, sizeof m, 0, 0, 5000, 0);
}

int main(void) {
  static struct Overrides overrides;
  struct Value value;
  uint32_t seen = 0;
  mach_port_t told = 0;  // the SpringBoard that has the latest report
  for (;;) {
    unsigned long size = sizeof value;
    if (sysctlbyname("net.idroid.cellular", &value, &size, &seen, sizeof seen) == 0) {
      if (!seen) say("idroid-cellular: first report\n");
      seen = value.generation;
      overrides_from(&overrides, &value);
      told = 0;
    } else {
      const int e = *__error();
      if (e != kEagain && e != kEintr) {
        if (e != kEnoent) say("idroid-cellular: net.idroid.cellular failed\n");
        return 0;  // launchd starts it again only after a crash
      }
    }
    // The wait above ends each minute: a SpringBoard that started since has no overrides.
    while (seen) {
      mach_port_t port = 0;
      int failed = bootstrap_look_up(bootstrap_port, "com.apple.UIKit.statusbarserver", &port);
      if (!failed) {
        if (port != told) {
          failed = post(port, &overrides);
          if (!failed) told = port;
          say(failed ? "idroid-cellular: SpringBoard did not take it\n" : "idroid-cellular: sent to SpringBoard\n");
        }
        // Keeps one right, so that the same SpringBoard has the same name the next time.
        if (failed || told != port) mach_port_deallocate(mach_task_self_, port);
        else {
          static mach_port_t kept;
          if (kept == port) mach_port_deallocate(mach_task_self_, port);
          else if (kept) mach_port_deallocate(mach_task_self_, kept);
          kept = port;
        }
      }
      if (!failed) break;
      sleep(2);
    }
  }
}
