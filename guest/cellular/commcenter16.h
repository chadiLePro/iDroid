// SPDX-License-Identifier: GPL-3.0-or-later

// What idroid-commcenter16.m does without Objective-C, tested on the host
// (tests/host/commcenter16test.c).
#pragma once
#include <stdint.h>

// net.idroid.cellular.settings (kernel/cellular.h).
enum {
  kKnown = 1u << 31, kDataOn = 1, kRoamingOn = 2, kSupports5G = 4, kAirplaneOn = 8, kRateShift = 4,  // CTDataRate: 3 LTE, 4 5G
};
enum { kWaitChange = 0, kSetData = 1, kSetRoaming = 2, kSetRate = 3, kSetAirplane = 4, kSetLowPower = 5 };
static inline int rate_of(uint32_t settings) { return (int)(settings >> kRateShift & 7); }

// Whether iOS's airplane mode, now `shown`, is one its user picked, for Android to follow. Not
// before Android's own state is known and iOS shows it (`told`), and not what came from Android.
static inline int picked_airplane(uint32_t settings, int told, int shown) {
  return told && (settings & kKnown) && !(settings & kAirplaneOn) != !shown;
}

static inline const char* skip_digits(const char* t) {
  while (*t >= '0' && *t <= '9') ++t;
  return t;
}

// Past one type of an extended method encoding, without the offset after it.
static inline const char* skip_type(const char* t) {
  while (*t == 'r' || *t == 'n' || *t == 'N' || *t == 'o' || *t == 'O' || *t == 'R' || *t == 'V' || *t == '^') ++t;
  if (*t == '@') {
    ++t;
    if (*t == '"') {
      for (++t; *t && *t != '"'; ++t) {}
      return *t ? t + 1 : t;
    }
    if (*t != '?') return t;
    if (*++t != '<') return t;
  }
  if (*t == '<' || *t == '{' || *t == '(' || *t == '[') {
    const char open = *t, close = open == '<' ? '>' : open == '{' ? '}' : open == '(' ? ')' : ']';
    int depth = 0;
    int quoted = 0;
    for (; *t; ++t) {
      if (*t == '"') quoted = !quoted;
      if (quoted) continue;
      if (*t == open) ++depth;
      if (*t == close && --depth == 0) return t + 1;
    }
    return t;
  }
  return *t ? t + 1 : t;
}

static inline int starts(const char* s, const char* with) {
  while (*with) if (*s++ != *with++) return 0;
  return 1;
}

// Of a method that answers through a block: `block`, the block's place among the arguments after
// self and _cmd, and `error`, the NSError's among the block's own (-1: it has none). False for a
// method without such a block, or with one this file cannot call (floats, or too many arguments).
static inline int reply_block(const char* types, int* block, int* error) {
  const char* t = skip_digits(skip_type(types));
  t = skip_digits(skip_type(t));  // self
  t = skip_digits(skip_type(t));  // _cmd
  for (int i = 0; *t; ++i) {
    if (i >= 6 || *t == 'f' || *t == 'd') return 0;
    if (starts(t, "@?<")) {
      *block = i;
      *error = -1;
      t = skip_type(t + 3);         // what it returns
      t = skip_type(t);             // itself
      for (int k = 0; *t && *t != '>'; ++k, t = skip_type(t)) {
        if (k >= 6 || *t == 'f' || *t == 'd' || *t == '{') return 0;
        if (starts(t, "@\"NSError\"")) *error = k;
      }
      return *t == '>';
    }
    t = skip_digits(skip_type(t));
  }
  return 0;
}

// The programs that get the phone's settings; every other gets the answers of a device without a
// modem's daemon, as before there was one here. 1: Settings, 2: Control Center (SpringBoard).
static inline int client_of(const char* path) {
  if (starts(path, "/Applications/Preferences.app/Preferences")) return 1;
  if (starts(path, "/System/Library/CoreServices/SpringBoard.app/SpringBoard")) return 2;
  return 0;
}
