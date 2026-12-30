// SPDX-License-Identifier: GPL-3.0-or-later

// iOS 16.6.1's status bar data and overrides (UIKitCore's Objective-C type encoding of
// UIStatusBarServerListener's _overrides), and a report of net.idroid.cellular as such.
#pragma once
#include <stddef.h>
#include <stdint.h>

// kernel/cellular.h's Report, after its number.
struct Sim {
  uint8_t status, bars, type;  // the first one's bars, 0x80: iOS's Wi-Fi is off
  char carrier[61];
};
struct Value {
  uint32_t generation;
  struct Sim sims[2];
};
_Static_assert(sizeof(struct Value) == 132, "net.idroid.cellular's layout");

// The items of a SIM card, first and second, in itemIsEnabled.
enum { kItems = 46 };
static const uint8_t kSignalItem[2] = {4, 5}, kServiceItem[2] = {6, 7}, kNetworkItem[2] = {9, 10};

struct BarData {
  uint8_t enabled[kItems];
  char time[64], short_time[64], date[256];
  int32_t signal_raw[2], signal_bars[2];
  char service[2][100], service_crossfade[2][100], service_images[2][100], operator_directory[1024];
  uint32_t service_type[2];  // 0: in service
  uint8_t low_data;
  int32_t wifi_raw, wifi_bars;
  uint8_t wifi_low_data;
  uint32_t network[2];
  uint8_t other[0xc4d - 0x838];
  uint8_t flags;  // 8: a second SIM card
  uint8_t rest[0xf28 - 0xc4e];
};
_Static_assert(offsetof(struct BarData, signal_raw) == 0x1b0 && offsetof(struct BarData, signal_bars) == 0x1b8 &&
                   offsetof(struct BarData, service) == 0x1c0 && offsetof(struct BarData, service_type) == 0x818 &&
                   offsetof(struct BarData, network) == 0x830 && offsetof(struct BarData, flags) == 0xc4d &&
                   sizeof(struct BarData) == 0xf28,
               "StatusBarData");

struct Overrides {
  uint8_t enabled[kItems];  // the items whose `values.enabled` counts
  uint8_t fields[4];        // little-endian bits: the values that count
  uint8_t pad[2];
  uint32_t lock;
  uint8_t more, pad2[7];    // `more`, bit 3: the second SIM card's flag counts
  struct BarData values;
};
_Static_assert(offsetof(struct Overrides, fields) == 0x2e && offsetof(struct Overrides, more) == 0x38 &&
                   offsetof(struct Overrides, values) == 0x40 && sizeof(struct Overrides) == 0xf68,
               "StatusBarOverrideData");

// iOS 16's network number of STStatusBarDataCellularEntry's type (kernel/cellular.h), which
// its status bar maps back (_UIStatusBarDataConverter); -1: none.
static inline int network16(uint8_t type) {
  static const int8_t of[] = {-1, 7, 0, 1, 2, 3, 4, 8, 9, 10, 11, 12, 13, 14};
  return type < sizeof of ? of[type] : -1;
}

static inline void overrides_from(struct Overrides* o, const struct Value* v) {
  uint8_t* bytes = (uint8_t*)o;
  for (size_t i = 0; i < sizeof *o; ++i) ((volatile uint8_t*)bytes)[i] = 0;  // (no memset here)
  uint32_t fields = 0;
  // iOS's Wi-Fi symbol, in the network's item: an override that is not enabled hides it.
  if (v->sims[0].bars & 0x80) o->enabled[kNetworkItem[0]] = o->enabled[kNetworkItem[1]] = 1;
  int at = 0;  // a phone whose only card is in the second slot shows it as its first
  for (int i = 0; i < 2; ++i) {
    const struct Sim* sim = &v->sims[i];
    if (!sim->status) continue;
    const int served = sim->status == 5, network = served ? network16(sim->type) : -1;
    o->enabled[kSignalItem[at]] = o->values.enabled[kSignalItem[at]] = 1;
    o->enabled[kServiceItem[at]] = o->values.enabled[kServiceItem[at]] = 1;
    // iOS keeps its Wi-Fi symbol in the same item, as network 5: without a name to show, it is iOS's.
    if (network >= 0) {
      o->enabled[kNetworkItem[at]] = o->values.enabled[kNetworkItem[at]] = 1;
      o->values.network[at] = (uint32_t)network;
      fields |= 1u << (15 + at);
    }
    const int bars = sim->bars & 0x7f;
    o->values.signal_bars[at] = !served ? 0 : bars > 4 ? 4 : bars;
    for (size_t c = 0; c < sizeof sim->carrier - 1 && sim->carrier[c]; ++c) o->values.service[at][c] = sim->carrier[c];
    fields |= (1u << 4 | 1u << 6 | 1u << 11) << at;  // bars, name, service
    if (at == 1) {
      o->more |= 1 << 3;
      o->values.flags |= 1 << 3;
    }
    ++at;
  }
  for (int i = 0; i < 4; ++i) o->fields[i] = (uint8_t)(fields >> (8 * i));
}
