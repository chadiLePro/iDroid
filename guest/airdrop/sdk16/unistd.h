// SPDX-License-Identifier: GPL-3.0-or-later

// What AirDrop.m uses of iOS, declared for scripts/build-airdrop16.sh, which has no Apple SDK.
#pragma once
#include "sys/stat.h"
#define F_OK 0
int access(const char*, int);
int truncate(const char*, off_t);
int unlink(const char*);
int getpid(void);
