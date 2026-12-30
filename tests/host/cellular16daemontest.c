// SPDX-License-Identifier: GPL-3.0-or-later

// iOS 16's idroid-cellular against a SpringBoard that starts late, refuses once and restarts.
#undef NDEBUG
#define main daemon_main
#include "../../guest/cellular/idroid-cellular16.c"
#undef main

#include <assert.h>
#include <stdio.h>
#include <string.h>

mach_port_t mach_task_self_ = 1, bootstrap_port = 2;
static int step, looked, posts, slept, error_number;
static mach_port_t board = 100;
static int references[300];

int* __error(void) { return &error_number; }
unsigned sleep(unsigned s) { slept += (int)s; return 0; }
long write(int fd, const void* text, unsigned long n) { (void)text; assert(fd == 2); return (long)n; }
int mach_port_deallocate(mach_port_t task, mach_port_t port) {
  assert(task == 1 && references[port] > 0);
  --references[port];
  return 0;
}
int bootstrap_look_up(mach_port_t from, const char* name, mach_port_t* port) {
  assert(from == 2 && !strcmp(name, "com.apple.UIKit.statusbarserver"));
  if (looked++ == 0) return 1102;
  ++references[*port = board];
  return 0;
}
int mach_msg(struct Message* m, int options, uint32_t size, uint32_t limit, mach_port_t in, uint32_t timeout, mach_port_t n) {
  assert(options == 0x11 && size == 0x38 && !limit && !in && timeout && !n);
  // As _UIStatusBarPostStatusBarOverrideData makes it and __XPostStatusBarOverrideData checks it.
  const unsigned char* b = (const unsigned char*)m;
  uint32_t w[14];
  memcpy(w, b, sizeof w);
  assert(w[0] == 0x80000013 && w[1] == 0x38 && w[2] == board && !w[3] && !w[4] && w[5] == 0x80ed && w[6] == 1);
  uint64_t at;
  memcpy(&at, b + 0x1c, 8);
  assert(w[9] == 0x01000100 && w[10] == 0xf68 && w[13] == 0xf68);
  assert(((const struct Overrides*)at)->values.signal_bars[0] == (step < 4 ? 2 : 1));
  return ++posts == 1 ? 0x10000003 : 0;
}
int sysctlbyname(const char* name, void* value, unsigned long* size, void* seen, unsigned long seen_size) {
  assert(!strcmp(name, "net.idroid.cellular") && *size == 132 && seen_size == 4);
  struct Value v = {.generation = 7, .sims = {{5, 2, 6, "BASE"}}};
  uint32_t had;
  memcpy(&had, seen, 4);
  switch (++step) {
    case 1: assert(!had); error_number = 35; return -1;  // no report yet: nothing to send
    case 2: assert(!had && !looked); break;
    case 3: assert(had == 7 && posts == 2 && slept == 4); error_number = 35; return -1;  // still the same SpringBoard
    case 4: assert(posts == 2); v.generation = 8; v.sims[0].bars = 1; break;
    case 5: assert(had == 8 && posts == 3); board = 200; error_number = 35; return -1;  // another SpringBoard
    default: assert(posts == 4 && references[100] == 0 && references[200] == 1); error_number = 2; return -1;
  }
  memcpy(value, &v, sizeof v);
  return 0;
}

int main(void) {
  assert(daemon_main() == 0 && step == 6);
  puts("cellular16daemontest: ok");
}
