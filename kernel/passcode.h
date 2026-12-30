// SPDX-License-Identifier: GPL-3.0-or-later

// iOS 16's passcode: what AppleKeyStore answers about it, and who may unlock.
//
// The one authority is a file beside the root, passcode.key (mode 0600, outside the guest):
// a salt and the stretched hash of the passcode, never the passcode, with the wrong attempts
// so far and until when the next has to wait. No file is no passcode; the app removes it for
// someone who forgot theirs (after Android's own lock), while iOS is stopped.
//
// A passcode can be set only where the app allows it, by a file passcode.on beside the other at
// the boot (IosPasscode.java): iOS's Lock Screen has to be on for it. Without that file there is
// none, whatever passcode.key says. passcode.state tells the app whether iOS is locked ('1').
//
// What this is not: the files and keychain of iOS are not encrypted under the passcode, as
// there is no Secure Enclave to hold such a key. It locks iOS's screen and answers its apps.
// For the same reason a boot starts locked but as one that was unlocked before: nothing in iOS
// has to wait for a first unlock.
//
// Policy sits here apart from the shared state (passcode.cpp), to be tested alone
// (tests/host/passcodetest.cpp).
#pragma once
#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

#include "aks_crypto.h"

namespace idroid::passcode {

constexpr size_t kMaxLength = 256;
constexpr uint32_t kMagic = 0x43504449;  // 'IDPC'
constexpr uint32_t kIterations = 60000;

struct Record {
  uint32_t magic = 0, iterations = 0;
  uint32_t failed = 0, reserved = 0;
  uint64_t blocked_until = 0;  // seconds of the wall clock
  uint8_t salt[16] = {};
  uint8_t hash[32] = {};
};
static_assert(sizeof(Record) == 72);

inline bool valid(const Record& r) {
  return r.magic == kMagic && r.iterations >= 1000 && r.iterations <= 1000000;
}

// The wait after this many wrong attempts in a row, in seconds: iOS's own steps. Never for good,
// and nothing is ever erased.
inline uint32_t delay_after(uint32_t failed) {
  if (failed < 5) return 0;
  if (failed == 5) return 60;
  if (failed == 6) return 5 * 60;
  if (failed <= 8) return 15 * 60;
  return 60 * 60;
}

// Seconds until the next attempt. A clock that was set back does not make the wait longer than
// it was at the start.
inline uint32_t backoff(const Record& r, uint64_t now) {
  if (r.blocked_until <= now) return 0;
  return static_cast<uint32_t>(std::min<uint64_t>(r.blocked_until - now, delay_after(r.failed)));
}

// Counts an attempt before it is checked, so that ending the process does not undo it.
inline void count_attempt(Record& r, uint64_t now) {
  if (r.failed < 1000) ++r.failed;
  r.blocked_until = now + delay_after(r.failed);
}

inline void hash(const uint8_t* code, size_t length, const Record& r, uint8_t out[32]) {
  aks::crypto::pbkdf2_sha512(code, length, r.salt, sizeof r.salt, r.iterations, out, 32);
}

inline Record make(const uint8_t* code, size_t length, const uint8_t salt[16], uint32_t iterations = kIterations) {
  Record r;
  r.magic = kMagic;
  r.iterations = iterations;
  memcpy(r.salt, salt, sizeof r.salt);
  hash(code, length, r, r.hash);
  return r;
}

inline bool matches(const Record& r, const uint8_t* code, size_t length) {
  uint8_t got[32];
  hash(code, length, r, got);
  const bool same = aks::crypto::ct_memeq(got, r.hash, sizeof got);
  aks::crypto::secure_zero(got, sizeof got);
  return same;
}

// aks_get_lock_state's bits: locked 1, no passcode 2, unlocked since boot 4.
inline uint32_t lock_flags(bool set, bool locked) { return set ? (locked ? 1u : 0u) | 4u : 2u | 4u; }

// aks_get_device_state's DER: a SET of SEQUENCE {UTF8String key, INTEGER value}. MobileKeyBag
// reads "sls" (0 unlocked, 1 locked, 3 no passcode), "sb" (seconds to wait) and "sfa" (wrong
// attempts); what is not there is 0.
inline std::vector<uint8_t> device_state(bool set, bool locked, uint32_t wait, uint32_t failed) {
  std::vector<uint8_t> body;
  auto put = [&](const char* key, uint32_t value) {
    std::vector<uint8_t> number;
    do number.insert(number.begin(), static_cast<uint8_t>(value));
    while (value >>= 8);
    if (number.front() & 0x80) number.insert(number.begin(), 0);
    const size_t length = strlen(key);
    body.push_back(0x30);
    body.push_back(static_cast<uint8_t>(2 + length + 2 + number.size()));
    body.push_back(0x0c);
    body.push_back(static_cast<uint8_t>(length));
    body.insert(body.end(), key, key + length);
    body.push_back(0x02);
    body.push_back(static_cast<uint8_t>(number.size()));
    body.insert(body.end(), number.begin(), number.end());
  };
  if (set) {
    put("sb", wait);
    put("sfa", failed);
  }
  put("sls", set ? (locked ? 1 : 0) : 3);
  std::vector<uint8_t> out = {0x31, static_cast<uint8_t>(body.size())};
  out.insert(out.end(), body.begin(), body.end());
  return out;
}

// aks_verify_password's input: a count (u32), then each item's length (u32) and its bytes, padded
// to 4. The first is the passcode, the second the credential context to note it in, or empty.
struct Verify {
  const uint8_t* code = nullptr;
  size_t length = 0;
  const uint8_t* context = nullptr;  // 16 bytes, or null
};
inline bool parse_verify(const uint8_t* in, size_t size, Verify& out) {
  uint32_t count = 0;
  if (!in || size < 4) return false;
  memcpy(&count, in, 4);
  if (count != 2) return false;
  size_t at = 4;
  const uint8_t* item[2];
  uint32_t length[2];
  for (int i = 0; i < 2; ++i) {
    if (size - at < 4) return false;
    memcpy(&length[i], in + at, 4);
    at += 4;
    if (length[i] > size - at) return false;
    item[i] = in + at;
    at += std::min<size_t>((static_cast<size_t>(length[i]) + 3) & ~size_t{3}, size - at);
  }
  if (length[0] > kMaxLength || (length[1] != 0 && length[1] != 16)) return false;
  out = {item[0], length[0], length[1] ? item[1] : nullptr};
  return true;
}

// ---- the state every guest process shares (passcode.cpp) ----

enum class Result { kOk, kWrong, kWait, kError };

// Before the first fork. `root` is the guest's root, whose parent holds the file.
void init(const char* root);
// The app allows a passcode in this boot. Without it AppleKeyStore answers as it did without one.
bool allowed();
bool is_set();
bool locked();
void state(uint32_t* flags, std::vector<uint8_t>* der);
void lock();
// Whether `code` is the passcode; `unlock` also unlocks the device.
Result check(const uint8_t* code, size_t length, bool unlock);
// Sets, changes or (length 0) removes the passcode; `old` has to match one that is set.
Result change(const uint8_t* old_code, size_t old_length, const uint8_t* code, size_t length);

uint64_t add_interest(uint32_t port, const uint64_t refs[8], uint64_t service_node);
void before_fork();
void after_fork(bool child);

}  // namespace idroid::passcode
