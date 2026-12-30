// SPDX-License-Identifier: GPL-3.0-or-later

// A report of the phone's SIM cards as iOS 16's status bar overrides, at the offsets UIKitCore reads.
#undef NDEBUG
#include "../../guest/cellular/status_bar16.h"

#include <assert.h>
#include <stdio.h>
#include <string.h>

static uint32_t word(const struct Overrides* o, int at) {
  uint32_t v;
  memcpy(&v, (const char*)o + at, 4);
  return v;
}

int main(void) {
  struct Overrides o, none;
  memset(&none, 0, sizeof none);
  struct Value v = {.generation = 1, .sims = {{5, 3, 10, "Proximus"}, {5, 4, 6, "BASE"}}};
  memset(&o, 0xff, sizeof o);
  overrides_from(&o, &v);
  const unsigned char* b = (const unsigned char*)&o;
  for (int i = 0; i < 46; ++i) {
    const int sim = (i >= 4 && i <= 7) || i == 9 || i == 10;
    assert(b[i] == sim && b[0x40 + i] == sim);
  }
  assert(word(&o, 0x2e) == (0x3u << 4 | 0x3u << 6 | 0x3u << 11 | 0x3u << 15));
  assert(b[0x38] == 8 && b[0xc8d] == 8);
  assert(word(&o, 0x1f8) == 3 && word(&o, 0x1fc) == 4);
  assert(!strcmp((const char*)b + 0x200, "Proximus") && !strcmp((const char*)b + 0x264, "BASE"));
  assert(word(&o, 0x858) == 0 && word(&o, 0x85c) == 0);
  assert(word(&o, 0x870) == 11 && word(&o, 0x874) == 4);

  // The only card in the second slot, without a network's name (on Wi-Fi).
  struct Value second = {.generation = 2, .sims = {{0}, {5, 9, 0, "BASE"}}};
  overrides_from(&o, &second);
  assert(b[4] && b[6] && !b[9] && !(word(&o, 0x2e) >> 15 & 3) && b[0x44] && b[0x46] && !b[0x49] && !b[5] && !b[7] && !b[10]);
  assert(word(&o, 0x1f8) == 4 && !b[0x38] && !strcmp((const char*)b + 0x200, "BASE"));

  // No service: no bars and no network. An unknown network has no name. No card: iOS's own.
  struct Value lost = {.generation = 3, .sims = {{2, 4, 6, "BASE"}, {5, 1, 200, "X"}}};
  overrides_from(&o, &lost);
  assert(b[0x44] && !b[0x49] && !b[0x4a] && word(&o, 0x1f8) == 0 && word(&o, 0x1fc) == 1);
  memset(v.sims, 0, sizeof v.sims);
  overrides_from(&o, &v);
  assert(!memcmp(&o, &none, sizeof o));

  // iOS's Wi-Fi off: no Wi-Fi symbol, but the network's name once the data goes over the SIM card.
  struct Value off = {.generation = 4, .sims = {{5, 0x83, 0, "Proximus"}, {0}}};
  overrides_from(&o, &off);
  assert(b[9] && !b[0x49] && b[10] && !b[0x4a] && b[0x44] && word(&o, 0x1f8) == 3);
  off.sims[0].type = 10;
  overrides_from(&o, &off);
  assert(b[9] && b[0x49] && !b[0x4a] && word(&o, 0x870) == 11);

  // iOS 16's table from its numbers to the entry's types, read from UIKitCore.
  static const int types[] = {2, 3, 4, 5, 6, 5, 5, 1, 7, 8, 9, 10, 11, 12, 13};
  assert(network16(0) == -1);
  for (int t = 1; t <= 13; ++t) assert(types[network16((uint8_t)t)] == t);
  puts("cellular16test: ok");
}
