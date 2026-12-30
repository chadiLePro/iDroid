#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Build tools/heicpng for the phone: build.sh <prefix with libheif and libde265> <their sources>
# (libde265 1.0.16 and libheif 1.20.2, static, arm64 Android, libde265 the only codec).
set -e
cd "$(dirname "$0")/../.."
NDK="${ANDROID_NDK:?}"
B="$NDK/toolchains/llvm/prebuilt/$(ls "$NDK/toolchains/llvm/prebuilt" | head -1)/bin"
mkdir -p build/android
"$B/aarch64-linux-android31-clang++" -std=c++20 -O2 -Wall -Wextra -fPIE -pie -static-libstdc++ \
  -Wl,-z,max-page-size=16384 -I"$1/include" tools/heicpng/main.cc "$1/lib/libheif.a" "$1/lib/libde265.a" -lz \
  -o build/android/heicpng
{ echo "== libheif 1.20.2"; cat "$2/libheif/COPYING"; echo; echo "== libde265 1.0.16"; cat "$2/libde265/COPYING"; echo; } \
  > build/android/heicpng-LICENSES.txt
