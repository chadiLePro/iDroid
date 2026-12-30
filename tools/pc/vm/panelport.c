// SPDX-License-Identifier: GPL-3.0-or-later
//
// Carries ikernel's panel link (kernel/hostlink.h) over the machine's virtio serial port: the
// emulated network takes many seconds for one picture. The PC's end of the port is a socket
// that serves one viewer at a time; each viewer gets a connection of its own to ikernel.
//   panelport /dev/vportNpM PORT
// SIGUSR1: the PC's viewer is another (iOS was woken): start its connection anew.
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

enum { kFrame = 0x42464449, kRoom = 1 << 20 };

static volatile sig_atomic_t g_again;
static void again(int sig) { (void)sig, g_again = 1; }

static char g_out[kRoom], g_in[4096];

// Where in ikernel's stream the bytes given to the PC end: a record that was begun is made
// whole, so that the viewer finds the next connection's first record.
struct Framing {
  uint32_t head[4];
  size_t have;     // of head
  uint64_t body;   // still to come
};

static void follow(struct Framing* f, const char* at, size_t n) {
  while (n) {
    if (f->body) {
      const size_t k = n < f->body ? n : (size_t)f->body;
      f->body -= k, at += k, n -= k;
      continue;
    }
    const size_t k = n < sizeof f->head - f->have ? n : sizeof f->head - f->have;
    memcpy((char*)f->head + f->have, at, k);
    f->have += k, at += k, n -= k;
    if (f->have == sizeof f->head) {
      f->have = 0;
      if (f->head[0] == kFrame) f->body = (uint64_t)f->head[1] * f->head[2] * 4;
    }
  }
}

// 1: written; 0: the viewer left (or is another).
static int to_pc(int port, const char* at, size_t n) {
  while (n) {
    const ssize_t k = write(port, at, n);
    if (k > 0) {
      at += k, n -= (size_t)k;
      continue;
    }
    if (g_again || (k < 0 && errno != EAGAIN && errno != EINTR)) return 0;
    struct pollfd p = {port, POLLOUT, 0};
    if (poll(&p, 1, 1000) > 0 && (p.revents & POLLHUP)) return 0;
  }
  return 1;
}

static int dial(int number) {
  const int s = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
  struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons((uint16_t)number)};
  a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
  if (connect(s, (struct sockaddr*)&a, sizeof a) == 0) return s;
  close(s);
  return -1;
}

static void serve(int port, int s) {
  struct Framing f = {0};
  while (!g_again) {
    struct pollfd p[2] = {{port, POLLIN, 0}, {s, POLLIN, 0}};
    if (poll(p, 2, -1) < 0) continue;
    if (p[0].revents & POLLHUP) return;
    if (p[0].revents & POLLIN) {
      const ssize_t k = read(port, g_in, sizeof g_in);
      if (k > 0 && send(s, g_in, (size_t)k, MSG_NOSIGNAL) != k) break;
    }
    if (p[1].revents) {
      // As much as is there, up to a write's room: each write is a turn of the emulator's.
      const ssize_t k = recv(s, g_out, sizeof g_out, 0);
      if (k <= 0) break;
      if (!to_pc(port, g_out, (size_t)k)) return;
      follow(&f, g_out, (size_t)k);
    }
  }
  if (g_again) return;
  memset(g_out, 0, sizeof g_out);
  for (uint64_t rest = f.have ? sizeof f.head - f.have : f.body; rest;) {
    const size_t k = rest < sizeof g_out ? (size_t)rest : sizeof g_out;
    if (!to_pc(port, g_out, k)) return;
    rest -= k;
  }
}

int main(int argc, char** argv) {
  if (argc != 3) return fprintf(stderr, "usage: panelport DEVICE PORT\n"), 2;
  struct sigaction sa = {.sa_handler = again};
  sigaction(SIGUSR1, &sa, NULL);
  const int port = open(argv[1], O_RDWR | O_NONBLOCK | O_CLOEXEC);
  if (port < 0) return perror(argv[1]), 1;
  for (;;) {
    struct pollfd p = {port, 0, 0};
    poll(&p, 1, 0);
    int s = -1;
    if (!(p.revents & POLLHUP)) s = dial(atoi(argv[2]));
    if (s < 0) {
      usleep(200000);
      continue;
    }
    g_again = 0;
    serve(port, s);
    close(s);
  }
}
