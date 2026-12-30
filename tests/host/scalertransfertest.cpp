// SPDX-License-Identifier: GPL-3.0-or-later
// Exercise the real scaler method, not only copy(): request validation, holds,
// CPU access order, NV12/P010 pixels and metadata-only rejection diagnostics.
// Standalone on an arm64 Linux host from the repository root:
// g++ -std=c++20 -O1 -g -pthread -fsanitize=address,undefined tests/host/scalertransfertest.cpp kernel/scaler.cpp -o /tmp/scaler-transfer
// ASAN_OPTIONS=detect_leaks=0 /tmp/scaler-transfer
#include <pthread.h>

#include <algorithm>
#include <cmath>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include "../../kernel/iosurface.h"
#include "../../kernel/log.h"
#include "../../kernel/scaler.h"

namespace {
struct Surface {
  idroid::iosurface::Props props{};
  std::vector<uint8_t> bytes;
  int holds = 0;
  bool exists = true;
} source, destination;
std::string access, diagnostics;
int failures;
constexpr int32_t bad = static_cast<int32_t>(0xe00002c2), missing = static_cast<int32_t>(0xe00002f0),
                  unsupported = static_cast<int32_t>(0xe00002c7);
void expect(bool ok, const char* message) {
  printf("%s %s\n", ok ? "ok  " : "FAIL", message);
  failures += !ok;
}
void reset(bool ten = false) {
  source = {};
  destination = {};
  auto& s = source.props;
  s.width = 16, s.height = 12, s.pixel_format = ten ? 0x78343230 : 0x34323076;
  s.plane_count = 2;
  s.planes[0] = {16, 12, 0, 64, 64 * 12, uint16_t(ten ? 2 : 1), 1, 1};
  s.planes[1] = {8, 6, 64 * 12, 64, 64 * 6, uint16_t(ten ? 4 : 2), 1, 1};
  s.alloc_size = 64 * 18;
  source.bytes.resize(s.alloc_size);
  for (unsigned plane = 0; plane < 2; ++plane)
    for (unsigned y = 0; y < s.planes[plane].height; ++y)
      for (unsigned x = 0; x < s.planes[plane].width * (plane ? 2 : 1); ++x) {
        auto* p = source.bytes.data() + s.planes[plane].offset + y * 64 + x * (ten ? 2 : 1);
        if (ten) {
          const uint16_t value = uint16_t((plane ? 512 : 940) << 6);
          memcpy(p, &value, sizeof value);
        } else *p = plane ? 128 : 235;
      }
  auto& d = destination.props;
  d.width = 16, d.height = 12, d.pixel_format = 0x42475241;
  d.bytes_per_row = 64, d.bytes_per_element = 4, d.element_width = 1, d.element_height = 1;
  d.alloc_size = 64 * 12;
  destination.bytes.assign(d.alloc_size, 42);
  access.clear();
  diagnostics.clear();
}
void put(std::string& request, size_t at, uint64_t value, size_t size = 8) {
  memcpy(request.data() + at, &value, size);
}
std::string request() {
  std::string r(0x1b0, 0);
  put(r, 0, 1, 4);
  put(r, 4, 2, 4);
  return r;
}
void refused(const std::string& request, int32_t result, const char* reason) {
  const auto before = destination.bytes;
  expect(idroid::scaler::method(1, request) == result, reason);
  expect(diagnostics.find(reason) != std::string::npos, "first refusal has a specific metadata-only reason");
  expect(destination.bytes == before && access.empty(), "refusal never touches pixels or CPU ownership");
  expect(source.holds == 0 && destination.holds == 0, "refusal drops every acquired surface hold");
}
}  // namespace

namespace idroid {
uint32_t g_log_mask = static_cast<uint32_t>(Log::kMissing);
void logf(const char* format, ...) {
  char line[2048];
  va_list args;
  va_start(args, format);
  vsnprintf(line, sizeof line, format, args);
  va_end(args);
  diagnostics += line;
  diagnostics += '\n';
}
// Keep the method deterministic; Pool::run uses its synchronous path.
int create_host_thread(pthread_t*, const pthread_attr_t*, void* (*)(void*), void*) { return 1; }
namespace iosurface {
bool hold(uint32_t id, Props* props, void** bytes) {
  Surface* surface = id == 1 ? &source : id == 2 ? &destination : nullptr;
  if (!surface || !surface->exists) return false;
  *props = surface->props;
  *bytes = surface->bytes.data();
  ++surface->holds;
  return true;
}
void unhold(uint32_t id) { --(id == 1 ? source : destination).holds; }
void cpu_reads(uint32_t id) { expect(id == 1 && source.holds, "source retained across CPU read"); access += 'R'; }
void cpu_writes(uint32_t id) { expect(id == 2 && destination.holds, "destination retained across CPU write"); access += 'W'; }
}  // namespace iosurface
}  // namespace idroid

// iOS 16's request for a recording's frame: a BGRA screen into a smaller 420f surface.
void screen_copy16() {
  constexpr unsigned sw = 1170, sh = 2532, dw = 888, dh = 1920, stride = 896;
  source = {}, destination = {};
  auto& s = source.props;
  s.width = sw, s.height = sh, s.pixel_format = 0x42475241;
  s.bytes_per_row = sw * 4, s.bytes_per_element = 4, s.element_width = 1, s.element_height = 1;
  s.alloc_size = sw * 4 * sh;
  source.bytes.resize(s.alloc_size);
  // Smooth in x and y, so that the picture's value at a point is the formula's.
  auto colour = [](double x, double y, double* rgb) {
    rgb[0] = 255 * x / sw, rgb[1] = 255 * y / sh, rgb[2] = 255 * (1 - x / sw);
  };
  for (unsigned y = 0; y < sh; ++y)
    for (unsigned x = 0; x < sw; ++x) {
      double c[3];
      colour(x + .5, y + .5, c);
      uint8_t* p = source.bytes.data() + y * s.bytes_per_row + x * 4;
      p[0] = uint8_t(c[2] + .5), p[1] = uint8_t(c[1] + .5), p[2] = uint8_t(c[0] + .5), p[3] = 255;
    }
  auto& d = destination.props;
  d.width = dw, d.height = dh, d.pixel_format = 0x34323066, d.plane_count = 2, d.matrix = 6;
  d.planes[0] = {dw, dh, 0, stride, stride * dh, 1, 1, 1};
  d.planes[1] = {dw / 2, dh / 2, stride * dh, stride, stride * dh / 2, 2, 1, 1};
  d.alloc_size = stride * dh * 3 / 2;
  destination.bytes.assign(d.alloc_size, 42);
  access.clear(), diagnostics.clear();
  std::string r(0x170, 0);
  put(r, 0, 1, 4), put(r, 4, 2, 4);
  expect(!idroid::scaler::screen_copy16(1, r) && access == "RW", "iOS 16: the whole screen into a 420f frame");
  double worst = 0;
  bool padding = true;
  for (unsigned y = 0; y < dh; ++y) {
    for (unsigned x = 0; x < dw; ++x) {
      double c[3];
      colour((x + .5) * sw / dw, (y + .5) * sh / dh, c);
      const double luma = .299 * c[0] + .587 * c[1] + .114 * c[2];
      worst = std::max(worst, std::abs(luma - destination.bytes[y * stride + x]));
      if (x % 2 || y % 2) continue;
      colour((x + 1.) * sw / dw, (y + 1.) * sh / dh, c);
      const double l = .299 * c[0] + .587 * c[1] + .114 * c[2];
      const uint8_t* q = destination.bytes.data() + stride * dh + y / 2 * stride + x;
      worst = std::max({worst, std::abs(128 + (c[2] - l) / 1.772 - q[0]), std::abs(128 + (c[0] - l) / 1.402 - q[1])});
    }
    for (unsigned x = dw; x < stride; ++x) padding &= destination.bytes[y * stride + x] == 42;
  }
  printf("     largest difference %.2f codes\n", worst);
  expect(worst < 1.6 && padding, "iOS 16: its colours are BT.601's, full range, and no byte beside the picture is written");

  // A rectangle: iOS 16 has the destination's at 0x58.
  std::fill(destination.bytes.begin(), destination.bytes.end(), 42);
  put(r, 0x38, uint64_t(sw) << 16), put(r, 0x40, uint64_t(sh) << 16);
  put(r, 0x58, 100, 4), put(r, 0x5c, 200, 4), put(r, 0x60, 400, 4), put(r, 0x64, 800, 4);
  expect(!idroid::scaler::screen_copy16(1, r), "iOS 16: into a rectangle");
  bool inside = true;
  for (unsigned y = 0; y < dh; ++y)
    for (unsigned x = 0; x < dw; ++x)
      if (!(x >= 100 && x < 500 && y >= 200 && y < 1000)) inside &= destination.bytes[y * stride + x] == 42;
  expect(inside && destination.bytes[200 * stride + 100] != 42, "iOS 16: nothing outside the rectangle");

  put(r, 0x20, 1), access.clear();
  expect(idroid::scaler::screen_copy16(1, r.substr(0, 0x168)) == bad && access.empty(), "iOS 16: a short request is refused");
  destination = source;
  destination.holds = 0;
  std::string whole(0x170, 0);
  put(whole, 0, 1, 4), put(whole, 4, 2, 4);
  expect(idroid::scaler::screen_copy16(1, whole) == unsupported && access.empty(),
         "iOS 16: a copy into anything but a Y'CbCr surface is refused");
}

int main() {
  screen_copy16();
  reset();
  refused(std::string(8, 0), bad, "request-size");
  reset(); source.exists = false;
  refused(request(), missing, "reason surface src 1 held 0 dst 2 held 0");
  reset(); destination.exists = false;
  refused(request(), missing, "reason surface src 1 held 1 dst 2 held 0");
  reset(); source.props.pixel_format = 0x62336138;
  refused(request(), unsupported, "src-known 0 dst-known 1");
  reset(); source.props.planes[1].bytes_per_row = 1;
  refused(request(), unsupported, "src-known 0 dst-known 1");
  reset();
  destination.props.bytes_per_row = 1;
  refused(request(), unsupported, "src-known 1 dst-known 0");
  reset();
  auto transform = request(); put(transform, 0x20, 8);
  refused(transform, unsupported, "transform 0x8: unsupported");
  expect(diagnostics.find("src-known 1 dst-known 1") != std::string::npos,
         "unsupported transform retains both known layouts");
  reset();
  auto crop = request();
  put(crop, 0x28, 4ull << 16); put(crop, 0x30, 2ull << 16);
  put(crop, 0x38, 1280ull << 16); put(crop, 0x40, 720ull << 16);
  refused(crop, bad, "source-rect");
  reset();
  auto output = request();
  put(output, 0x60, 16, 4); put(output, 0x68, 4, 4); put(output, 0x6c, 4, 4);
  refused(output, bad, "destination-rect");
  reset();
  idroid::g_log_mask = 0;
  expect(idroid::scaler::method(1, crop) == bad && diagnostics.empty(), "diagnostics are silent without --log missing");
  idroid::g_log_mask = static_cast<uint32_t>(idroid::Log::kMissing);
  for (bool ten : {false, true}) {
    reset(ten);
    auto r = request();
    put(r, 0x28, 4ull << 16); put(r, 0x30, 2ull << 16);
    put(r, 0x38, 8ull << 16); put(r, 0x40, 8ull << 16);
    put(r, 0x60, 2, 4); put(r, 0x64, 1, 4); put(r, 0x68, 8, 4); put(r, 0x6c, 6, 4);
    expect(!idroid::scaler::method(1, r), ten ? "real P010 crop/resize succeeds" : "real NV12 crop/resize succeeds");
    bool correct = true;
    for (unsigned y = 0; y < 12; ++y)
      for (unsigned x = 0; x < 16; ++x)
        for (unsigned c = 0; c < 4; ++c) {
          const auto got = destination.bytes[y * 64 + x * 4 + c];
          correct &= x >= 2 && x < 10 && y >= 1 && y < 7 ? got >= 254 : got == 42;
        }
    expect(correct, "crop/resize writes white only inside the destination rectangle");
    expect(access == "RW", "CPU read/write dependencies precede the copy in order");
    expect(!source.holds && !destination.holds, "successful transfer releases both holds");
  }
  return failures ? EXIT_FAILURE : EXIT_SUCCESS;
}
