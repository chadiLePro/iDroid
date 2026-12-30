// SPDX-License-Identifier: GPL-3.0-or-later
//
// The PC's battery for iOS: ikernel's battery link (kernel/battery.h's Report) from what
// tools/pc/wsl/battery.sh read of it on the PC.
//   batteryport SOCKET FILE   sends FILE's reading when there is one, and again at each SIGUSR1
// A reading: PERCENT,STATUS,PLUGGED,PRESENT,TEMPERATURE,VOLTAGE,CURRENT,CHARGE,CYCLES
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

enum { kFields = 9 };

static int dial(const char* path) {
  struct sockaddr_un a = {.sun_family = AF_UNIX};
  strncpy(a.sun_path, path, sizeof a.sun_path - 1);
  for (;; usleep(50000)) {
    const int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (connect(fd, (struct sockaddr*)&a, sizeof a) == 0) return fd;
    close(fd);
  }
}

int main(int argc, char** argv) {
  if (argc != 3) return fprintf(stderr, "usage: batteryport SOCKET FILE\n"), 2;
  sigset_t again;
  sigemptyset(&again);
  sigaddset(&again, SIGUSR1);
  sigprocmask(SIG_BLOCK, &again, NULL);
  int link = dial(argv[1]);
  for (;;) {
    struct {
      uint32_t magic;
      int32_t v[kFields];
    } r = {.magic = 0x54424449};  // 'IDBT'
    int n = 0;
    FILE* f = fopen(argv[2], "r");
    if (f) {
      while (n < kFields && fscanf(f, "%d,", &r.v[n]) == 1) n++;
      fclose(f);
    }
    if (n == kFields && send(link, &r, sizeof r, MSG_NOSIGNAL) != sizeof r) {
      close(link);
      link = dial(argv[1]);
      continue;
    }
    int s;
    sigwait(&again, &s);
  }
}
