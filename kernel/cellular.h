// SPDX-License-Identifier: GPL-3.0-or-later

// The Android phone's SIM cards, sent by the app (CellularLink.java) over the battery link
// (hostlink.h) as 'IDCL' records. ikernel keeps the latest one in the shared arena, and
// idroid-cellular (guest/cellular) reads it with sysctl("net.idroid.cellular") to show it in
// iOS's status bar. Nothing that identifies a SIM card or its user is in it.
#pragma once
#include <cstdint>

namespace idroid::cellular {

inline constexpr uint32_t kMagic = 0x4c434449;  // 'IDCL'

// A SIM card as iOS's status bar shows it: `status` and `type` are the values of iOS's
// STStatusBarDataCellularEntry (CellularMapping.java makes them from Android's).
struct Sim {
  uint8_t status;    // 0: no SIM card, 2: no service, 5: in service
  uint8_t bars;      // 0 to 4
  uint8_t type;      // the network's name: 0 none, 4 3G, 5 4G, 6 LTE, 10 5G, 11 5G+, ...
  char carrier[61];  // UTF-8, NUL-terminated
};

struct Report {
  Sim sims[2];
};
static_assert(sizeof(Report) == 128);

// Makes the shared state: once, before the first fork.
void init();

// Keeps a report from the battery link's thread and wakes the reader. Drops an invalid one.
void report(const Report& r);

// Whether iOS's Wi-Fi is on. While it is off the reader hides the status bar's Wi-Fi symbol, which
// iOS draws empty instead as long as the phone's network still goes over Wi-Fi.
void wifi_power(bool on);
inline constexpr uint8_t kWifiOff = 0x80;  // in the first Sim's bars, as the reader gets them

// What of the phone's mobile data iOS's Cellular page and Control Center show and change: the app
// sends it as an 'IDCS' record, and idroid-commcenter (guest/cellular) reads it with
// sysctl("net.idroid.cellular.settings"). 0 until the app has sent it.
inline constexpr uint32_t kSettingsMagic = 0x53434449;  // 'IDCS'
inline constexpr uint32_t kSettingsKnown = 1u << 31, kDataOn = 1, kRoamingOn = 2, kSupports5G = 4,
                          kAirplaneOn = 8;
inline constexpr uint32_t kRateShift = 4;  // the fastest network allowed, iOS's CTDataRate: 3 LTE, 4 5G
void settings(uint32_t s);
uint32_t settings();
// Waits until the settings are other than `seen`; false after `timeout_ms` or on a signal.
bool wait_settings(uint32_t seen, int timeout_ms, uint32_t* now);

// The mobile data Android counted, in bytes, for iOS's "Current Period": the app sends it as an
// 'IDCU' record, and idroid-commcenter reads it with sysctl("net.idroid.cellular.usage").
inline constexpr uint32_t kUsageMagic = 0x55434449;  // 'IDCU'
struct Usage {
  struct Part {
    uint64_t home, roaming;
  };
  Part ios[2];    // this month and the one before: through this app, so iOS's own
  Part other[2];  // the phone's other apps, and Android itself
};
static_assert(sizeof(Usage) == 64);
void usage(const Usage& u);
bool usage(Usage* u);  // false before the first record

enum class Set : uint32_t { kData = 1, kRoaming = 2, kRate = 3, kAirplane = 4, kLowPower = 5 };
// kLowPower is none of the settings: iOS's Low Power Mode went on or off, for Android's battery saver.
// The guest's user changed one: it shows at once, and the app is asked (wifi::kCmdCellular) to do
// it, whose next record has what Android made of it. False for a value there is not, or no app.
bool set(Set what, uint32_t value);

// Waits until there is a report other than number `seen` (0: any); false when there is none
// after `timeout_ms`, or when a signal ends the wait.
bool wait(uint32_t seen, int timeout_ms, Report* out, uint32_t* generation);

}  // namespace idroid::cellular
