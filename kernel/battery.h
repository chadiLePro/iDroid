// SPDX-License-Identifier: GPL-3.0-or-later

// The battery's gauge. The registry describes the battery (an AppleSmartBattery, an
// IOPMPowerSource: tools/fwprep/registry.go); what it measures comes from the host over the
// battery link (hostlink.h) and is the kernel's, one for every process, as the gauge is one
// for the phone. powerd reads it as the service's properties and registers its interest in
// the service: a new reading is kIOPMMessageBatteryStatusHasChanged to its notification port.
#pragma once
#include <chrono>
#include <cstdint>

namespace idroid::battery {

// A reading, as the battery link carries it.
struct Report {
  int32_t percent;      // 0..100
  int32_t status;       // BatteryManager.BATTERY_STATUS_*
  int32_t plugged;      // BatteryManager.BATTERY_PLUGGED_* bits; 0: on battery
  int32_t present;
  int32_t temperature;  // 0.1 degrees Celsius
  int32_t voltage;      // mV
  int32_t current;      // mA into the battery, negative while it discharges
  int32_t charge;       // mAh left; -1: not known
  int32_t cycles;       // -1: not known
};
// What Android tells of the battery itself, on the same link as an 'IDBH' record; -1: not known.
struct Health {
  int32_t health;          // percent of the design capacity, as the phone's maker counts it
  int32_t cycles;          // as Report's, where Android's own count is missing
  int32_t design;          // mAh
  int32_t charge_seconds;  // until it is full, while it charges
};
inline constexpr uint32_t kHealthMagic = 0x48424449;  // 'IDBH'
void health(const Health& h);

// The rate Android holds the screen at below what it can, in Hz, for its battery saver or for heat;
// 0: it does not. On the same link, as an 'IDPR' record.
inline constexpr uint32_t kScreenMagic = 0x52504449;  // 'IDPR'
void screen_hz(uint32_t hz);
uint32_t screen_hz();

// All of it, for Settings' Battery page: sysctl net.idroid.battery (guest/panel/Battery16.c).
struct Details {
  Report report;
  int32_t health, design, charge_seconds;
  int32_t full;  // mAh, worked out from the charge left; 0: not known
};
static_assert(sizeof(Details) == 52);
bool details(Details* out);

inline constexpr int32_t kStatusCharging = 2, kStatusFull = 5;  // BatteryManager's

// The reading every process shares: made once, before the first fork.
void init();

// Mark the battery link active (when --battery-socket is served), so interest
// notifications register even before the first reading arrives.
void enable();
bool enabled();

// Wait briefly for the Android provider before the first guest program runs.
bool wait_for_report();
bool wait_for_report_until(std::chrono::steady_clock::time_point deadline);

// A new reading (the battery link's thread).
void report(const Report& r);

// The last reading; false before the first.
bool current(Report* out, int64_t* full_charge);

// A client's interest in the battery: its notification port, the references the
// notification carries back and the service's registry node. The caller transfers
// the initial notifier right with the registration reply.
uint64_t add_interest(uint32_t port, const uint64_t refs[8], uint64_t service_node);
void before_fork();
void after_fork(bool child);

}  // namespace idroid::battery
