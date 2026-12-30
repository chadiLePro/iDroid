// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <stddef.h>
struct timeval { long tv_sec; int tv_usec; };
enum { SOL_SOCKET = 0xffff, SO_SNDTIMEO = 0x1005, SO_RCVTIMEO = 0x1006, SO_NOSIGPIPE = 0x1022, SHUT_RDWR = 2 };
int setsockopt(int, int, int, const void*, unsigned);
int shutdown(int, int);
long send(int, const void*, size_t, int);
