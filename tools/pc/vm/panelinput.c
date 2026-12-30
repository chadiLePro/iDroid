// SPDX-License-Identifier: GPL-3.0-or-later
//
// The mouse and the keyboard of the PC's window, which QEMU gives this Linux as input devices,
// as a finger and a USB keyboard on ikernel's panel link (kernel/hostlink.h).
//   panelinput PORT
// Function keys: F1 the home gesture, F2 the side button, F3 and F4 volume down and up.
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <netinet/in.h>
#include <poll.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

enum { kTouch = 0x43544449, kButton = 0x594B4449, kKeyboard = 0x424B4449, kKey = 0x4B4B4449, kNoGpu = 0x504E4449 };
enum { kDown, kMove, kUp, kDevices = 8 };

// Linux's key codes as USB's (HID page 7), from keycodemapdb's table.
static const uint8_t kUsages[256] = {
    [1] = 41, [2] = 30, [3] = 31, [4] = 32, [5] = 33, [6] = 34, [7] = 35, [8] = 36, [9] = 37,
    [10] = 38, [11] = 39, [12] = 45, [13] = 46, [14] = 42, [15] = 43, [16] = 20, [17] = 26,
    [18] = 8, [19] = 21, [20] = 23, [21] = 28, [22] = 24, [23] = 12, [24] = 18, [25] = 19,
    [26] = 47, [27] = 48, [28] = 40, [29] = 224, [30] = 4, [31] = 22, [32] = 7, [33] = 9,
    [34] = 10, [35] = 11, [36] = 13, [37] = 14, [38] = 15, [39] = 51, [40] = 52, [41] = 53,
    [42] = 225, [43] = 49, [44] = 29, [45] = 27, [46] = 6, [47] = 25, [48] = 5, [49] = 17,
    [50] = 16, [51] = 54, [52] = 55, [53] = 56, [54] = 229, [55] = 85, [56] = 226, [57] = 44,
    [58] = 57, [59] = 58, [60] = 59, [61] = 60, [62] = 61, [63] = 62, [64] = 63, [65] = 64,
    [66] = 65, [67] = 66, [68] = 67, [69] = 83, [70] = 71, [71] = 95, [72] = 96, [73] = 97,
    [74] = 86, [75] = 92, [76] = 93, [77] = 94, [78] = 87, [79] = 89, [80] = 90, [81] = 91,
    [82] = 98, [83] = 99, [85] = 148, [86] = 100, [87] = 68, [88] = 69, [89] = 135, [90] = 146,
    [91] = 147, [92] = 138, [93] = 136, [94] = 139, [95] = 140, [96] = 88, [97] = 228, [98] = 84,
    [99] = 70, [100] = 230, [102] = 74, [103] = 82, [104] = 75, [105] = 80, [106] = 79,
    [107] = 77, [108] = 81, [109] = 78, [110] = 73, [111] = 76, [113] = 127, [114] = 129,
    [115] = 128, [116] = 102, [117] = 103, [119] = 72, [121] = 133, [122] = 144, [123] = 145,
    [124] = 137, [125] = 227, [126] = 231, [127] = 101, [128] = 120, [129] = 121, [131] = 122,
    [132] = 119, [133] = 124, [134] = 116, [135] = 125, [136] = 126, [137] = 123, [138] = 117,
    [139] = 118, [140] = 251, [142] = 248, [150] = 240, [152] = 249, [158] = 241, [159] = 242,
    [161] = 236, [163] = 235, [164] = 232, [165] = 234, [166] = 233, [173] = 250, [176] = 247,
    [177] = 245, [178] = 246, [179] = 182, [180] = 183, [183] = 104, [184] = 105, [185] = 106,
    [186] = 107, [187] = 108, [188] = 109, [189] = 110, [190] = 111, [191] = 112, [192] = 113,
    [193] = 114, [194] = 115,
};

struct Record {
  uint32_t magic, a, b;
  union { uint32_t u; float f; } c, d;
};
_Static_assert(sizeof(struct Record) == 20, "a panel record");

struct Keyboard {
  uint32_t magic, slot, vendor, product, flags;
  char uuid[40], name[128];
};
_Static_assert(sizeof(struct Keyboard) == 188, "a panel keyboard");

static int g_link = -1, g_keyboard = 0;

static void give(const void* at, size_t n) {
  if (g_link >= 0 && send(g_link, at, n, MSG_NOSIGNAL) != (ssize_t)n) close(g_link), g_link = -1;
}

static void touch(uint32_t phase, float x, float y) {
  give(&(struct Record){.magic = kTouch, .a = 1, .b = phase, .c.f = x, .d.f = y}, sizeof(struct Record));
}

static void button(uint32_t usage, uint32_t down) {
  give(&(struct Record){.magic = kButton, .a = 0x0C, .b = usage, .c.u = down}, sizeof(struct Record));
}

// The keyboard is there only while it is typed on: with one, UIKit keeps a focus for its arrow
// keys, for which SpringBoard goes over every view of the screen again and again. On an emulated
// processor that took it seconds each time, with the picture and the touches standing still.
enum { kKeyboardSeconds = 180 };
static time_t g_keyed;
static time_t now(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec;
}
static void keyboard(int there) {
  g_keyboard = there;
  give(&(struct Keyboard){.magic = kKeyboard, .slot = 0, .vendor = 0x0627, .product = 1, .flags = there ? 1 | 8 : 0,
                          .uuid = "1d201d00-0000-4000-8000-000000000001", .name = "PC Keyboard"}, sizeof(struct Keyboard));
}

// The first touch, which the launcher ends iOS's slow start for (tools/pc/gpu/main.go, settle).
static void touched(void) {
  static int said;
  if (said) return;
  said = 1;
  const int fd = open("/dev/console", O_WRONLY | O_NOCTTY | O_CLOEXEC);
  if (fd < 0) return;
  dprintf(fd, "PC: touched\n");
  close(fd);
}

static void home_gesture(void) {
  touched();
  touch(kDown, 0.5f, 0.995f);
  for (int i = 1; i <= 12; i++) {
    nanosleep(&(struct timespec){0, 16000000}, NULL);
    touch(kMove, 0.5f, 0.995f - 0.05f * (float)i);
  }
  touch(kUp, 0.5f, 0.395f);
}

// Where a press comes down. iOS takes a swipe for one over the edge (Home, Notification Center,
// Control Center) only where it begins at the edge, and a mouse stops short of it: one
// that comes down in the band beside an edge comes down at it.
static float rim(float at, float band) { return at < band ? 0.001f : at > 1 - band ? 0.999f : at; }

static void key(unsigned code, int value) {
  if (value == 2) return;  // iOS repeats keys itself
  if (code == KEY_F1) {
    if (value) home_gesture();
  } else if (code == KEY_F2) button(0x30, (uint32_t)value);
  else if (code == KEY_F3) button(0xEA, (uint32_t)value);
  else if (code == KEY_F4) button(0xE9, (uint32_t)value);
  else if (code < 256 && kUsages[code]) {
    if (!g_keyboard) keyboard(1);
    g_keyed = now();
    give(&(struct Record){.magic = kKey, .a = 0, .b = 7, .c.u = kUsages[code], .d.u = (uint32_t)value}, sizeof(struct Record));
  }
}

static void dial(int port) {
  g_link = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
  struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons((uint16_t)port)};
  a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
  if (connect(g_link, (struct sockaddr*)&a, sizeof a) != 0) {
    close(g_link), g_link = -1;
    return;
  }
  // No pictures the GPU's window shows itself; the others are read and dropped.
  give(&(struct Record){.magic = kNoGpu, .a = 1}, sizeof(struct Record));
  g_keyboard = 0;
}

int main(int argc, char** argv) {
  if (argc != 2) return fprintf(stderr, "usage: panelinput PORT\n"), 2;
  struct pollfd p[kDevices + 1];
  float scale[kDevices][2];
  int n = 1;
  for (int i = 0; i < kDevices; i++) {
    char name[32];
    snprintf(name, sizeof name, "/dev/input/event%d", i);
    const int fd = open(name, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) continue;
    struct input_absinfo x = {0}, y = {0};
    ioctl(fd, EVIOCGABS(ABS_X), &x), ioctl(fd, EVIOCGABS(ABS_Y), &y);
    scale[n - 1][0] = x.maximum > 0 ? 1.0f / (float)x.maximum : 0;
    scale[n - 1][1] = y.maximum > 0 ? 1.0f / (float)y.maximum : 0;
    p[n++] = (struct pollfd){fd, POLLIN, 0};
  }
  if (n == 1) return fprintf(stderr, "panelinput: no input devices\n"), 1;
  static char drop[1 << 20];
  float x = 0, y = 0;
  int held = 0, press = 0, moved = 0;
  for (;;) {
    if (g_link < 0) {
      dial(atoi(argv[1]));
      held = 0;
    }
    p[0] = (struct pollfd){g_link, POLLIN, 0};
    if (poll(p, (nfds_t)n, g_link < 0 ? 500 : g_keyboard ? 5000 : -1) < 0) continue;
    if (g_keyboard && now() - g_keyed > kKeyboardSeconds) keyboard(0);
    if (p[0].revents) {
      const ssize_t k = recv(g_link, drop, sizeof drop, MSG_DONTWAIT);
      if (k == 0 || (k < 0 && errno != EAGAIN && errno != EINTR)) close(g_link), g_link = -1;
    }
    for (int i = 1; i < n; i++) {
      struct input_event e;
      while ((p[i].revents & POLLIN) && read(p[i].fd, &e, sizeof e) == sizeof e) {
        if (e.type == EV_ABS && e.code == ABS_X) x = (float)e.value * scale[i - 1][0], moved = 1;
        else if (e.type == EV_ABS && e.code == ABS_Y) y = (float)e.value * scale[i - 1][1], moved = 1;
        else if (e.type == EV_KEY && e.code == BTN_LEFT) press = e.value != 0;
        else if (e.type == EV_KEY && e.code < BTN_MISC) key(e.code, e.value);
        else if (e.type == EV_SYN) {
          if (press != held) {
            if (press) touched(), touch(kDown, x, rim(y, 0.03f));
            else touch(kUp, x, y);
            held = press;
          }
          else if (held && moved) touch(kMove, x, y);
          moved = 0;
        }
      }
    }
  }
}
