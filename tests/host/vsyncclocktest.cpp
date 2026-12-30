// SPDX-License-Identifier: GPL-3.0-or-later

// Host test of the beat of iOS 16's vsync notifications (kernel/vsync_clock.h).
//   scripts/test-host.sh
#include <cstdint>
#include <cstdio>
#include <cstdlib>

#include "../../kernel/vsync_clock.h"

namespace {

int failures;

void check(bool ok, const char* what) {
  printf("%s %s\n", ok ? "ok" : "FAIL", what);
  if (!ok) ++failures;
}

constexpr uint64_t kPeriod = 1000000000ull / 120;

int64_t off(uint64_t beat, uint64_t refresh, uint64_t period) {
  int64_t d = static_cast<int64_t>(beat - refresh) % static_cast<int64_t>(period);
  if (d > static_cast<int64_t>(period) / 2) d -= period;
  if (d < -static_cast<int64_t>(period) / 2) d += period;
  return d;
}

}  // namespace

int main() {
  {
    using idroid::vsync_every;
    check(vsync_every(120, 0) == 1 && vsync_every(120, 120) == 1 && vsync_every(60, 120) == 1, "a screen that is not held has every beat");
    check(vsync_every(120, 60) == 2 && vsync_every(120, 59) == 2 && vsync_every(120, 30) == 4, "at half its rate, every other");
    check(vsync_every(120, 90) == 1 && vsync_every(120, 48) == 1 && vsync_every(120, 1) == 1, "no part of it that is not whole");
    idroid::VsyncClock clock(kPeriod);
    const uint64_t first = clock.next(1000000000ull);
    const uint64_t second = clock.next(first, 2);
    check(second == first + 2 * kPeriod && clock.next(second + 5 * kPeriod, 2) == second + 6 * kPeriod, "half the beats, in phase");
    check(clock.next(second + 6 * kPeriod) == second + 7 * kPeriod, "and all of them again");
  }
  {
    // Wakeups up to 3 ms late do not add up: 1200 beats are ten seconds.
    idroid::VsyncClock clock(kPeriod);
    const uint64_t start = 5000000000ull;
    uint64_t now = start, beat = 0;
    for (int i = 0; i < 1200; ++i) {
      beat = clock.next(now);
      now = beat + (i * 7919 % 3000) * 1000;
    }
    check(beat == start + 1200 * kPeriod, "late wakeups do not delay the beats after them");
  }
  {
    idroid::VsyncClock clock(kPeriod);
    const uint64_t first = clock.next(1000000000ull);
    const uint64_t now = first + 5 * kPeriod + kPeriod / 3;
    const uint64_t beat = clock.next(now);
    check(beat == first + 6 * kPeriod, "missed beats are skipped, in phase");
    check(clock.next(beat) == beat + kPeriod, "and one beat follows, not a burst");
  }
  {
    // A screen at 119.88 Hz, half a period off: the beat comes onto its refreshes and stays.
    idroid::VsyncClock clock(kPeriod);
    const uint64_t real = 8341675;
    const uint64_t base = 1000000000ull + kPeriod / 2;
    uint64_t now = 1000000000ull, last = 0;
    int64_t worst = 0;
    bool steady = true;
    for (int i = 0; i < 2400; ++i) {
      const uint64_t beat = clock.next(now);
      if (last && (beat - last < kPeriod - kPeriod / 32 - 1 || beat - last > kPeriod + kPeriod / 32 + 1)) steady = false;
      last = beat;
      now = beat + 100000;
      if (i > 600 && llabs(off(beat, base, real)) > worst) worst = llabs(off(beat, base, real));
      clock.observe(base + (beat - base) / real * real);
    }
    check(steady, "no beat is moved by more than a thirty-second of a period");
    check(worst < 200000, "the beat stays within 0.2 ms of the screen's refresh");
  }
  {
    idroid::VsyncClock clock(kPeriod);
    clock.observe(123);  // before the first beat: nothing to move
    const uint64_t beat = clock.next(1000000000ull);
    clock.observe(0);
    check(clock.next(beat) == beat + kPeriod, "no report, no change");
    check(idroid::VsyncClock(0).period() == 1, "a period of zero does not divide");
  }
  return failures != 0;
}
