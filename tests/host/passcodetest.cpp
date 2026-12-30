// SPDX-License-Identifier: GPL-3.0-or-later

// Host test of kernel/passcode.h: the record's hash, the delays between attempts, and the forms
// iOS 16's MobileKeyBag reads and sends.
#include "../../kernel/passcode.h"

#include <cstdio>
#include <string>

using namespace idroid::passcode;

static int failures = 0;
static void check(bool ok, const char* what) {
  if (!ok) {
    fprintf(stderr, "FAIL: %s\n", what);
    ++failures;
  }
}
static const uint8_t* bytes(const char* s) { return reinterpret_cast<const uint8_t*>(s); }

static std::string verify_input(uint32_t count, const std::string& code, const std::string& context) {
  std::string s(reinterpret_cast<const char*>(&count), 4);
  for (const auto& item : {code, context}) {
    const uint32_t n = static_cast<uint32_t>(item.size());
    s.append(reinterpret_cast<const char*>(&n), 4);
    s += item;
    s.resize((s.size() + 3) & ~size_t{3}, '\0');
  }
  return s;
}

int main() {
  const uint8_t salt[16] = {1, 2, 3}, other[16] = {4, 5, 6};
  Record r = make(bytes("123456"), 6, salt, 1000);
  check(valid(r), "a new record is valid");
  check(matches(r, bytes("123456"), 6), "the passcode matches");
  check(!matches(r, bytes("123457"), 6) && !matches(r, bytes("12345"), 5) && !matches(r, bytes("1234567"), 7) &&
            !matches(r, bytes(""), 0),
        "no other does");
  check(memcmp(make(bytes("123456"), 6, other, 1000).hash, r.hash, 32) != 0, "the salt is in the hash");
  check(std::string(reinterpret_cast<const char*>(&r), sizeof r).find("123456") == std::string::npos,
        "the record does not have the passcode");
  Record bad = r;
  bad.iterations = 0;
  check(!valid(bad) && !valid(Record{}), "a damaged record is not valid");

  uint64_t now = 1000000;
  for (int i = 0; i < 4; ++i) count_attempt(r, now);
  check(backoff(r, now) == 0, "four wrong ones do not wait");
  const uint32_t steps[] = {60, 300, 900, 900, 3600, 3600};
  for (uint32_t step : steps) {
    count_attempt(r, now);
    check(backoff(r, now) == step, "the wait after each further one");
    check(backoff(r, now + step - 1) == 1 && backoff(r, now + step) == 0, "and its end");
  }
  check(backoff(r, 10) == 3600, "a clock set back does not lengthen it");

  check(lock_flags(false, false) == 6 && lock_flags(true, true) == 5 && lock_flags(true, false) == 4,
        "the lock state's flags");
  const std::vector<uint8_t> none = {0x31, 10, 0x30, 8, 0x0c, 3, 's', 'l', 's', 0x02, 1, 3};
  check(device_state(false, false, 0, 0) == none, "without a passcode the state is as it was");
  const std::vector<uint8_t> waits = {0x31, 33,   0x30, 8, 0x0c, 2, 's', 'b', 0x02, 2, 0x03, 0x84,
                                      0x30, 8,    0x0c, 3, 's',  'f', 'a', 0x02, 1, 7,
                                      0x30, 8,    0x0c, 3, 's',  'l', 's', 0x02, 1, 1};
  auto got = device_state(true, true, 900, 7);
  check(got.size() == static_cast<size_t>(got[1]) + 2, "the set's size");
  check(std::vector<uint8_t>(got.begin() + 2, got.end()) == std::vector<uint8_t>(waits.begin() + 2, waits.end()),
        "locked, with its wait and wrong attempts");
  got = device_state(true, false, 200, 0);
  check(got[2 + 7] == 2 && got[2 + 8] == 0 && got[2 + 9] == 200, "a number with its top bit set stays positive");
  check(got.back() == 0, "unlocked");

  Verify v;
  const std::string context(16, 'c');
  std::string in = verify_input(2, "12345", context);
  check(parse_verify(bytes(in.data()), in.size(), v) && v.length == 5 && !memcmp(v.code, "12345", 5) && v.context &&
            !memcmp(v.context, context.data(), 16),
        "a passcode with a context");
  in = verify_input(2, "123456", "");
  check(parse_verify(bytes(in.data()), in.size(), v) && v.length == 6 && !v.context, "and without");
  in = verify_input(3, "123456", "");
  check(!parse_verify(bytes(in.data()), in.size(), v), "another count is refused");
  in = verify_input(2, "123456", "short");
  check(!parse_verify(bytes(in.data()), in.size(), v), "so is a context of another size");
  in = verify_input(2, std::string(257, '1'), "");
  check(!parse_verify(bytes(in.data()), in.size(), v), "and a passcode too long");
  in = verify_input(2, "123456", context);
  bool cut = true;
  for (size_t n = 0; n < in.size(); ++n) cut &= !parse_verify(bytes(in.data()), n, v);
  check(cut, "and any that is cut short");
  uint32_t huge = 0xfffffffe;
  memcpy(in.data() + 4, &huge, 4);
  check(!parse_verify(bytes(in.data()), in.size(), v), "and a length past the end");

  if (failures) return 1;
  printf("passcodetest: all ok\n");
}
