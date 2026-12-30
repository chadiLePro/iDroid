// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#define EINTR 4
int* __error(void);
#define errno (*__error())
