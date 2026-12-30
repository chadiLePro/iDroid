// SPDX-License-Identifier: GPL-3.0-or-later

#include "cellular.h"

#include <atomic>
#include <cstring>
#include <ctime>
#include <new>

#include "shm.h"
#include "wifi.h"

namespace idroid::cellular {
namespace {

struct Shared {
  shm::Lock lock;
  std::atomic<uint32_t> generation{0};  // of `latest`, and what the reader waits on
  Report latest{};
  bool wifi_off = false;
  Usage usage{};
  bool usage_known = false;
  std::atomic<uint32_t> settings{0};       // what wait_settings waits on
};
Shared* g_shared = nullptr;

bool valid(const Sim& s) {
  return (s.status == 0 || s.status == 2 || s.status == 5) && s.bars <= 4 && s.type <= 15 &&
         memchr(s.carrier, 0, sizeof s.carrier);
}

int64_t boottime_ns() {
  timespec ts{};
  clock_gettime(CLOCK_BOOTTIME, &ts);
  return int64_t{ts.tv_sec} * 1000000000 + ts.tv_nsec;
}

}  // namespace

void init() { g_shared = new (shm::alloc(sizeof(Shared))) Shared(); }

void report(const Report& r) {
  if (!g_shared || !valid(r.sims[0]) || !valid(r.sims[1])) return;
  {
    shm::Hold hold(g_shared->lock);
    g_shared->latest = r;
    g_shared->generation.fetch_add(1, std::memory_order_release);
  }
  shm::futex_wake_all(&g_shared->generation);
}

void wifi_power(bool on) {
  if (!g_shared) return;
  {
    shm::Hold hold(g_shared->lock);
    if (g_shared->wifi_off == !on) return;
    g_shared->wifi_off = !on;
    if (g_shared->generation.load(std::memory_order_relaxed) == 0) return;  // no report yet
    g_shared->generation.fetch_add(1, std::memory_order_release);
  }
  shm::futex_wake_all(&g_shared->generation);
}

void settings(uint32_t s) {
  if (!g_shared || !(s & kSettingsKnown)) return;
  if (g_shared->settings.exchange(s, std::memory_order_acq_rel) == s) return;
  shm::futex_wake_all(&g_shared->settings);
}

uint32_t settings() { return g_shared ? g_shared->settings.load(std::memory_order_acquire) : 0; }

void usage(const Usage& u) {
  if (!g_shared) return;
  shm::Hold hold(g_shared->lock);
  g_shared->usage = u;
  g_shared->usage_known = true;
}

bool usage(Usage* u) {
  if (!g_shared) return false;
  shm::Hold hold(g_shared->lock);
  *u = g_shared->usage;
  return g_shared->usage_known;
}

bool wait_settings(uint32_t seen, int timeout_ms, uint32_t* now) {
  if (!g_shared) return false;
  const int64_t deadline = boottime_ns() + int64_t{timeout_ms} * 1000000;
  for (;;) {
    *now = settings();
    if (*now != seen) return true;
    const int64_t left = deadline - boottime_ns();
    bool interrupted = false;
    if (left <= 0 || !shm::wait(&g_shared->settings, seen, left, &interrupted) || interrupted) return false;
  }
}

bool set(Set what, uint32_t value) {
  if (what == Set::kLowPower)
    return value <= 1 && wifi::ask_cellular(static_cast<uint32_t>(what) << 8 | value);
  uint32_t was = settings(), now;
  if (!was) return false;
  do {
    switch (what) {
      case Set::kData:
      case Set::kRoaming:
      case Set::kAirplane: {
        if (value > 1) return false;
        const uint32_t bit = what == Set::kData ? kDataOn : what == Set::kRoaming ? kRoamingOn : kAirplaneOn;
        now = value ? was | bit : was & ~bit;
        break;
      }
      case Set::kRate:
        if (value != 3 && !(value == 4 && (was & kSupports5G))) return false;
        now = (was & ~(7u << kRateShift)) | value << kRateShift;
        break;
      default: return false;
    }
  } while (!g_shared->settings.compare_exchange_weak(was, now, std::memory_order_acq_rel));
  if (!wifi::ask_cellular(static_cast<uint32_t>(what) << 8 | value)) {
    settings(was);
    return false;
  }
  shm::futex_wake_all(&g_shared->settings);
  return true;
}

bool wait(uint32_t seen, int timeout_ms, Report* out, uint32_t* generation) {
  if (!g_shared) return false;
  const int64_t deadline = boottime_ns() + int64_t{timeout_ms} * 1000000;
  for (;;) {
    const uint32_t now = g_shared->generation.load(std::memory_order_acquire);
    if (now != 0 && now != seen) break;
    const int64_t left = deadline - boottime_ns();
    bool interrupted = false;
    if (left <= 0 || !shm::wait(&g_shared->generation, now, left, &interrupted) || interrupted)
      return false;
  }
  shm::Hold hold(g_shared->lock);
  *out = g_shared->latest;
  if (g_shared->wifi_off) out->sims[0].bars |= kWifiOff;
  *generation = g_shared->generation.load(std::memory_order_relaxed);
  return true;
}

}  // namespace idroid::cellular
