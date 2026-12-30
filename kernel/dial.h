// SPDX-License-Identifier: GPL-3.0-or-later

// The number that iOS 16's Phone app, Contacts or a tel: link is to call. iOS has no modem here, so
// idroid-dialer16.dylib (guest/dialer/Dialer16.c) gives it to ikernel with sysctl("net.idroid.dial"),
// and the app opens Android's own dialer with it (HostDialer.java): the call is Android's, once
// the user starts it there. Never logged; ikernel forgets it once it is sent.
#pragma once
#include <cstddef>
#include <cstring>
#include <string_view>

namespace idroid::dial {

inline constexpr size_t kNumber = 64;  // with its NUL

enum class From { kNone, kUser, kLink };

// The programs the library is loaded into, and whether what they call may have come from a link.
inline From from(std::string_view exe) {
  if (exe == "/Applications/MobilePhone.app/MobilePhone" || exe.ends_with("/Contacts.app/Contacts")) return From::kUser;
  if (exe == "/Applications/InCallService.app/InCallService") return From::kLink;
  return From::kNone;
}

// What the library says of itself, for the log: 'H' with the hooks it has, or 'F'. -1: a number.
inline int report(const char* s, size_t n) {
  if (n != 2 || (s[0] != 'H' && s[0] != 'F') || s[1] < '0' || s[1] > '0' + 15) return -1;
  return s[1] - '0';
}

// A code such as *21# changes the line's settings, so it is not taken from a link, as in iOS.
inline bool valid(const char* s, size_t n, From f) {
  if (f == From::kNone || !n || n >= kNumber) return false;
  bool digit = false;
  for (size_t i = 0; i < n; ++i) {
    const char c = s[i];
    if (c >= '0' && c <= '9') digit = true;
    else if (c == '*' || c == '#') {
      if (f == From::kLink) return false;
    } else if (!memchr("+,;", c, 3)) return false;
  }
  return digit;
}

}  // namespace idroid::dial
