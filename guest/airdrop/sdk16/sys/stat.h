// SPDX-License-Identifier: GPL-3.0-or-later

// What AirDrop.m uses of iOS, declared for scripts/build-airdrop16.sh, which has no Apple SDK.
#pragma once
typedef long long off_t;
struct idroid_timespec { long tv_sec, tv_nsec; };
struct stat {  // Darwin's, arm64
  int st_dev;
  unsigned short st_mode, st_nlink;
  unsigned long long st_ino;
  unsigned st_uid, st_gid;
  int st_rdev;
  struct idroid_timespec st_atimespec, st_mtimespec, st_ctimespec, st_birthtimespec;
  off_t st_size;
  long long st_blocks;
  int st_blksize;
  unsigned st_flags, st_gen;
  int st_lspare;
  long long st_qspare[2];
};
_Static_assert(sizeof(struct stat) == 144 && __builtin_offsetof(struct stat, st_size) == 96, "stat");
#define S_ISREG(m) (((m) & 0170000) == 0100000)
int lstat(const char*, struct stat*);
int mkdir(const char*, unsigned short);
