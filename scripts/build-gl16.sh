#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds what iOS 16's OpenGL ES needs, into build/guest-gl16 as it lies in the root. The Metal
# bundle lowers GL shaders with the system's LLVM and GL code generator, at the paths later systems
# have them (RgfxGLLowering.cpp in work/src/reims-vgpu). iOS 16 has both, elsewhere:
#   GPUCompiler.framework/Versions/32023/Libraries/libLLVM.dylib  is /usr/lib/libLLVM.dylib
#   OpenGLES.framework/libGLVMPlugin32023.dylib                   is libGLVMPlugin.dylib
# Without them every GL shader is refused and an OpenGL ES game stays black. Each library made here
# has no code: it re-exports iOS 16's own. It needs the NDK's clang and ld64.lld, not a Mac.
set -eu
cd "$(dirname "$0")/.."
B="${LLVM_BIN:-$(ls -d "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin)}"
O=build/guest-gl16
W=build/guest-gl16.work
rm -rf "$O.new" "$W"
mkdir -p "$O.new" "$W"
trap 'rm -rf "$O.new" "$W"' EXIT
tbd() {  # FILE INSTALL-NAME SYMBOL
  printf -- "--- !tapi-tbd\ntbd-version: 4\ntargets: [ arm64-ios ]\ninstall-name: %s\nexports:\n  - targets: [ arm64-ios ]\n    symbols: [ %s ]\n...\n" "$2" "$3" > "$1"
}
tbd "$W/System.tbd" /usr/lib/libSystem.B.dylib dyld_stub_binder
echo 'static const int unused __attribute__((used)) = 0;' > "$W/empty.c"
"$B/clang" -target arm64-apple-ios16.0 -O2 -ffreestanding -fvisibility=hidden -c "$W/empty.c" -o "$W/empty.o"
forward() {  # PATH-IN-ROOT IDENTIFIER REAL-LIBRARY SYMBOL
  tbd "$W/real.tbd" "$3" "$4"
  mkdir -p "$O.new/$(dirname "$1")"
  "$B/ld64.lld" -arch arm64 -dylib -platform_version ios 16.0 16.0 -no_adhoc_codesign -headerpad 0x100 \
    -fixup_chains -install_name "/$1" "$W/empty.o" -reexport_library "$W/real.tbd" "$W/System.tbd" -o "$O.new/$1"
  python3 scripts/arm64e-macho.py "$O.new/$1"
  python3 scripts/sign-macho.py "$O.new/$1" "$2" guest/panel/parallax16-entitlements.plist
  chmod 755 "$O.new/$1"
}
forward System/Library/PrivateFrameworks/GPUCompiler.framework/Versions/32023/Libraries/libLLVM.dylib \
  dev.idroid.gl16.llvm /usr/lib/libLLVM.dylib _LLVMContextCreate
forward System/Library/Frameworks/OpenGLES.framework/libGLVMPlugin32023.dylib \
  dev.idroid.gl16.plugin /System/Library/Frameworks/OpenGLES.framework/libGLVMPlugin.dylib _oglCodeGenServiceInitialize
rm -rf "$O"
mv "$O.new" "$O"
find "$O" -type f -exec ls -l {} +
