// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
enum { O_RDWR = 2, O_CLOEXEC = 0x1000000 };
int open(const char*, int, ...);
