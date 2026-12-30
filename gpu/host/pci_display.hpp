// SPDX-License-Identifier: GPL-3.0-or-later

// DisplayOut (display_out.hpp) for a device in QEMU (pci_device.cpp): the window the panel's
// pictures are drawn into is QEMU's, on the PC's own screen, and the device draws there itself.
// It has no word of when a picture reached the screen, so none is given (Shown's glass_ns is 0).
#pragma once
#include <time.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <deque>
#include <mutex>
#include <string>

#include "display_pace.hpp"
#include "display_link.h"
#include "gpu_link.h"
#include "swap_images.hpp"

class DisplayOut {
 public:
  explicit DisplayOut(void (*)(const char* fmt, ...)) {}
  bool start(uint32_t width, uint32_t height, const std::string&) {
    width_ = width, height_ = height;
    return true;
  }
  uint32_t width() const { return width_; }
  uint32_t height() const { return height_; }
  int64_t display_period_ns() const { return 0; }
  bool showing() const { return true; }
  bool wait_until_showing(std::chrono::milliseconds, bool* still_hidden = nullptr) {
    if (still_hidden) *still_hidden = false;
    return true;
  }
  void set_release_callback(DisplayPace::ReleaseFn, void*, DisplayPace::AdmitFn = nullptr) {}
  bool defers_color() const { return true; }
  using ShowingFn = void (*)(void* ctx, bool showing, bool defers_color);
  void set_showing_callback(ShowingFn fn, void* ctx) { fn(ctx, true, true); }
  // Every release is signalled at once.
  bool defer_release(uint64_t, uint64_t, uint64_t) { return false; }
  void begin_unname(uint64_t) {}
  void end_unname(uint64_t) {}
  void hide() {}
  void note_presented(uint32_t, uint64_t = 0, const DisplayColorState& = {}) {}
  void forget_presented(uint32_t) {}
  void note_drawn(uint32_t swap) {
    if (!swap) return;
    std::lock_guard<std::mutex> hold(lock_);
    if (shown_.size() >= kKept) shown_.pop_front();
    shown_.push_back({swap, 0, 0});
    changed_.notify_one();
  }

  using Shown = idroid::gpulink::Shown;
  int take_shown(Shown* out, int max, uint64_t timeout_ms, unsigned) {
    std::unique_lock<std::mutex> hold(lock_);
    changed_.wait_for(hold, std::chrono::milliseconds(timeout_ms), [&] { return !shown_.empty(); });
    int n = 0;
    for (; n < max && !shown_.empty(); ++n) {
      out[n] = shown_.front();
      shown_.pop_front();
    }
    return n;
  }

 private:
  static constexpr size_t kKept = 32;
  uint32_t width_ = 0, height_ = 0;
  std::mutex lock_;
  std::condition_variable changed_;
  std::deque<Shown> shown_;
};
