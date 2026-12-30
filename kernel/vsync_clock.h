// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <algorithm>
#include <cstdint>

namespace idroid {

// The beat of iOS 16's vsync notifications (kernel/iokit.cpp), which its compositor draws a
// frame for each of. Beats are a period apart by absolute deadlines, so neither the time a
// notification takes to send nor the scheduler's wakeup delay adds to the next one. Where the
// host's screen tells when a picture was on the glass, the beat is pulled onto the screen's own
// refreshes a little at a time: two clocks a little apart would else drift through one another,
// and lose or repeat a frame each time they cross. Times are CLOCK_MONOTONIC nanoseconds.
class VsyncClock {
 public:
  explicit VsyncClock(uint64_t period) : period_(std::max<uint64_t>(period, 1)) {}

  uint64_t period() const { return period_; }

  // The beat after the last one that is still to come at `now`. Beats that were missed are
  // skipped, not sent in a burst: the compositor wants the latest only.
  uint64_t next(uint64_t now) {
    if (!beat_) {
      beat_ = now + period_;
      return beat_;
    }
    beat_ += period_;
    if (beat_ <= now) beat_ += ((now - beat_) / period_ + 1) * period_;
    return beat_;
  }

  // A picture was on the glass at `glass`, one of the screen's refreshes. The beat moves by an
  // eighth of how far it is off the nearest refresh, and by a thirty-second of a period at
  // most: one late report cannot make a frame visibly short or long.
  void observe(uint64_t glass) {
    if (!beat_ || !glass) return;
    const int64_t period = static_cast<int64_t>(period_);
    int64_t off = static_cast<int64_t>(glass - beat_) % period;
    if (off > period / 2) off -= period;
    if (off < -period / 2) off += period;
    const int64_t most = period / 32;
    beat_ += static_cast<uint64_t>(std::clamp(off / 8, -most, most));
  }

 private:
  uint64_t period_;
  uint64_t beat_ = 0;
};

}  // namespace idroid
