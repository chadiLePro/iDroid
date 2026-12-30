// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <stdint.h>
static inline uint32_t htonl(uint32_t v) { return __builtin_bswap32(v); }
static inline uint32_t ntohl(uint32_t v) { return __builtin_bswap32(v); }
