// SPDX-License-Identifier: GPL-3.0-or-later

// What AirDrop.m uses of iOS, declared for scripts/build-airdrop16.sh, which has no Apple SDK.
#pragma once
#include "sys/stat.h"
typedef struct FILE FILE;
#define NULL ((void*)0)
FILE* fopen(const char*, const char*);
int fclose(FILE*);
int fprintf(FILE*, const char*, ...) __attribute__((format(printf, 2, 3)));
int rename(const char*, const char*);
