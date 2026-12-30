#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds iOS 16's idroid-battery16.dylib (guest/panel/Battery16.c), which ikernel has Settings
# load, into build/guest-battery16, ad hoc signed. It needs the NDK's clang and ld64.lld, not a
# Mac. It is put in its place only once it is signed.
set -eu
cd "$(dirname "$0")/.."
B="${LLVM_BIN:-$(ls -d "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin)}"
O=build/guest-battery16
mkdir -p "$O"
T="$O/idroid-battery16.new"
trap 'rm -f "$T" "$O"/*.o "$O"/*.tbd' EXIT
printf -- "--- !tapi-tbd\ntbd-version: 4\ntargets: [ arm64-ios ]\ninstall-name: /usr/lib/libSystem.B.dylib\nexports:\n  - targets: [ arm64-ios ]\n    symbols: [ dyld_stub_binder, _sysctlbyname ]\n...\n" > "$O/System.tbd"
printf -- "--- !tapi-tbd\ntbd-version: 4\ntargets: [ arm64-ios ]\ninstall-name: /usr/lib/libobjc.A.dylib\nexports:\n  - targets: [ arm64-ios ]\n    symbols: [ %s ]\n...\n" \
  "_objc_getClass, _object_getClass, _sel_registerName, _class_respondsToSelector, _class_getMethodImplementation,
     _class_getInstanceMethod, _method_setImplementation, _class_addMethod" > "$O/objc.tbd"
"$B/clang" -target arm64-apple-ios16.0 -O2 -Wall -Wextra -Werror -ffreestanding -fno-stack-protector \
  -fvisibility=hidden -c guest/panel/Battery16.c -o "$O/battery.o"
"$B/ld64.lld" -arch arm64 -dylib -platform_version ios 16.0 16.0 -no_adhoc_codesign -headerpad 0x100 \
  -fixup_chains -init_offsets -install_name /usr/libexec/idroid-battery16.dylib \
  "$O/battery.o" "$O/System.tbd" "$O/objc.tbd" -o "$T"
python3 scripts/arm64e-macho.py "$T"
python3 scripts/sign-macho.py "$T" dev.idroid.battery16 guest/panel/battery16-entitlements.plist
chmod 755 "$T"
mv "$T" "$O/idroid-battery16.dylib"
ls -l "$O/idroid-battery16.dylib"
