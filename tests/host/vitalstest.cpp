// SPDX-License-Identifier: GPL-3.0-or-later

// Host test of kernel/vitals.h: the reading of a stat line, and the minute's line.
//   scripts/test-host.sh
#include "../../kernel/vitals.h"

#include <unistd.h>

using namespace idroid::vitals;
static int failures;
static void check(bool ok, const char* what) {
  printf("%s %s\n", ok ? "ok" : "FAIL", what);
  failures += !ok;
}

int main() {
  check(ticks_of("12 (a) b (c)) S 1 2 3 4 5 6 7 8 9 10 120 30 0 0 20 0 5 0") == 150, "a name with brackets");
  check(ticks_of("") == -1 && ticks_of("12 (a) S 1 2") == -1, "no line, a short line");
  check(read_ticks(getpid()) >= 0, "this process's own");
  check(read_ticks(1 << 30) == -1, "a process that is gone");
  constexpr int64_t kMin = kEveryNs;
  const Memory m{1602120, 7377332, 3542940, 4194300};
  Meter t;
  check(t.due(5), "the first look is due at once");
  check(t.look(5, 0, m, 0, {{10, 1000, "SpringBoard"}, {11, 50, "healthd"}}, 100).empty(), "the first starts the minute");
  check(!t.due(5 + kMin - 1) && t.due(5 + kMin), "then one a minute");
  // 100 ticks a second: 600 in a minute are 10%.
  const std::string line = t.look(5 + kMin, kMin, m, 4,
      {{10, 1600, "SpringBoard"}, {11, 50, "healthd"}, {12, 1200, "backboardd"}, {11, 60, "geod"}}, 100);
  check(line == "vitals: up 1 min, free 1564 of 7204 MB, swap 3459 of 4095 MB, 4 processes, 4 ended for memory, "
                "CPU 31% (backboardd 20%, SpringBoard 10%, geod 1%)", line.c_str());
  const std::string idle = t.look(5 + 2 * kMin, 2 * kMin, m, 4, {{10, 1600, "SpringBoard"}}, 100);
  check(idle.ends_with("CPU 0%"), idle.c_str());
  return failures != 0;
}
