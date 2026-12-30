// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

// One line a minute on how iOS runs, for comparing two versions by their logs: the time since
// it started, the phone's free memory and swap, the processes, those ended for memory so far,
// the CPU they took in the minute (100% is one core) and which three took the most. Names of
// programs only: nothing of what they do. Used by pid 1 alone (proc.cpp).
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace idroid::vitals {

constexpr int64_t kEveryNs = 60 * 1000000000LL;

// The CPU ticks of a /proc/<pid>/stat line (utime and stime), or -1. The name in it is in
// brackets and may hold anything, brackets and spaces too: it ends at the last one.
inline int64_t ticks_of(const char* stat) {
  const char* p = strrchr(stat, ')');
  if (!p) return -1;
  unsigned long long user = 0, system = 0;
  if (sscanf(p + 1, " %*c %*d %*d %*d %*d %*d %*u %*u %*u %*u %*u %llu %llu", &user, &system) != 2) return -1;
  return static_cast<int64_t>(user + system);
}

inline int64_t read_ticks(int host_pid) {
  char name[32], line[768];
  snprintf(name, sizeof name, "/proc/%d/stat", host_pid);
  FILE* f = fopen(name, "re");
  if (!f) return -1;
  const bool got = fgets(line, sizeof line, f);
  fclose(f);
  return got ? ticks_of(line) : -1;
}

struct Process {
  int host = 0;
  int64_t ticks = 0;
  std::string name;
};

struct Memory {
  long available_kb, total_kb, swap_used_kb, swap_total_kb;
};

class Meter {
 public:
  bool due(int64_t now) const { return !last_ || now - last_ >= kEveryNs; }

  // The line, or "" for the first look, which only starts the minute.
  std::string look(int64_t now, int64_t uptime_ns, const Memory& m, int ended, std::vector<Process> live,
                   long ticks_per_s) {
    const int64_t span = now - last_;
    const bool first = !last_;
    last_ = now;
    int64_t all = 0;
    std::vector<Process> took = live;
    for (Process& p : took) {
      // A process that was not there at the last look began since: all it took is of this minute.
      for (const Process& q : before_)
        if (q.host == p.host && q.name == p.name && q.ticks <= p.ticks) p.ticks -= q.ticks;
      all += p.ticks;
    }
    before_ = std::move(live);
    if (first || span <= 0 || ticks_per_s <= 0) return "";
    const auto percent = [&](int64_t t) {
      return static_cast<int>(t * 100 * 1000000000LL / ticks_per_s / span);
    };
    std::stable_sort(took.begin(), took.end(), [](const Process& a, const Process& b) { return a.ticks > b.ticks; });
    char out[512];
    int n = snprintf(out, sizeof out, "vitals: up %lld min, free %ld of %ld MB, swap %ld of %ld MB, %zu processes, "
                     "%d ended for memory, CPU %d%%",
                     static_cast<long long>(uptime_ns / kEveryNs), m.available_kb / 1024, m.total_kb / 1024,
                     m.swap_used_kb / 1024, m.swap_total_kb / 1024, took.size(), ended, percent(all));
    size_t named = 0;
    for (; named < took.size() && named < 3 && percent(took[named].ticks) > 0; ++named)
      n += snprintf(out + n, sizeof out - n, "%s%.40s %d%%", named ? ", " : " (", took[named].name.c_str(),
                    percent(took[named].ticks));
    if (named) snprintf(out + n, sizeof out - n, ")");
    return out;
  }

 private:
  int64_t last_ = 0;
  std::vector<Process> before_;
};

}  // namespace idroid::vitals
