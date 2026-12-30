// SPDX-License-Identifier: GPL-3.0-or-later

// What idroid-commcenter (iOS 16) makes of the methods it refuses, as 16.6.1's protocol has them.
#undef NDEBUG
#include "../../guest/cellular/commcenter16.h"

#include <assert.h>
#include <stdio.h>

static void method(const char* types, int block, int error) {
  int b = -9, e = -9;
  assert(reply_block(types, &b, &e));
  if (b != block || e != error) printf("%s: %d %d\n", types, b, e);
  assert(b == block && e == error);
}

int main(int argc, char** argv) {
  method("v24@0:8@?<v@?@\"CTXPCServiceSubscriptionInfo\"@\"NSError\">16", 0, 1);
  method("v32@0:8@\"CTXPCServiceSubscriptionContext\"16@?<v@?q@\"NSError\">24", 1, 1);
  method("v32@0:8@\"NSArray\"16@?<v@?@\"NSError\">24", 1, 0);
  method("v40@0:8@\"CTXPCServiceSubscriptionContext\"16@\"NSString\"24@?<v@?B@\"NSDictionary\"@\"NSError\">32", 2, 2);
  method("v36@0:8@\"CTServiceDescriptor\"16B24@?<v@?@\"NSError\">28", 2, 0);
  method("v24@0:8@?<v@?B>16", 0, -1);
  int b, e;
  assert(!reply_block("v24@0:8@\"NSString\"16", &b, &e));
  assert(!reply_block("v32@0:8d16@?<v@?@\"NSError\">24", &b, &e));
  assert(client_of("/Applications/Preferences.app/Preferences") == 1);
  assert(client_of("/System/Library/CoreServices/SpringBoard.app/SpringBoard") == 2);
  assert(client_of("/usr/libexec/locationd") == 0);
  // Airplane mode: asked of Android only where the user picked another than Android's.
  assert(picked_airplane(kKnown, 1, 1) && picked_airplane(kKnown | kAirplaneOn, 1, 0));
  assert(!picked_airplane(kKnown, 1, 0) && !picked_airplane(kKnown | kAirplaneOn | kDataOn, 1, 1));
  assert(!picked_airplane(0, 1, 1) && !picked_airplane(kKnown, 0, 1));  // Android's is not known, or not shown yet
  if (argc > 1) {  // a file of the protocol's types, one a line: each with a block must be understood
    static char line[4096];
    FILE* f = fopen(argv[1], "r");
    int all = 0, bad = 0;
    while (f && fgets(line, sizeof line, f)) {
      int has = 0, errors = 0;
      for (const char* p = line; *p; ++p) has |= starts(p, "@?<"), errors |= starts(p, "@\"NSError\"");
      if (!has) continue;
      ++all;
      if (!reply_block(line, &b, &e) || (e >= 0) != errors) ++bad, printf("not understood: %s", line);
    }
    printf("%d methods, %d not understood\n", all, bad);
  }
  puts("commcenter16test: ok");
}
