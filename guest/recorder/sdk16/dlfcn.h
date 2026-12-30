// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#define RTLD_DEFAULT ((void*)-2)
void* dlsym(void*, const char*);
