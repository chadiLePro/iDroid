#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds iOS 16's idroid-airdrop16.dylib (guest/airdrop/AirDrop.m), which ikernel has the AirDrop
# window load, into build/guest-airdrop16, ad hoc signed. It needs the NDK's clang and ld64.lld,
# not a Mac: what it uses of iOS is declared in guest/airdrop/sdk16. It is put in its place only
# once it is signed.
set -eu
cd "$(dirname "$0")/.."
B="${LLVM_BIN:-$(ls -d "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin)}"
O=build/guest-airdrop16
mkdir -p "$O"
T="$O/idroid-airdrop16.new"
trap 'rm -f "$T" "$O"/*.o "$O"/*.tbd' EXIT
tbd() {  # FILE INSTALL-NAME "SYMBOLS" "CLASSES"
  printf -- "--- !tapi-tbd\ntbd-version: 4\ntargets: [ arm64-ios ]\ninstall-name: '%s'\nexports:\n  - targets: [ arm64-ios ]\n    symbols: [ %s ]\n    objc-classes: [ %s ]\n...\n" \
    "$2" "$3" "$4" > "$O/$1.tbd"
}
tbd System /usr/lib/libSystem.B.dylib "_access, _fclose, _fopen, _fprintf, _getpid, _lstat, _mkdir, _rename, _strcmp, _time,
  _truncate, _unlink, _dispatch_after, _dispatch_async, _dispatch_time, __dispatch_main_q, __NSConcreteStackBlock,
  __NSConcreteGlobalBlock, __Block_object_assign, __Block_object_dispose, _bzero, _memset, _memcpy, dyld_stub_binder" ""
tbd objc /usr/lib/libobjc.A.dylib "_objc_msgSend, _objc_msgSendSuper2, _objc_getClass, _class_getSuperclass, _class_getInstanceMethod,
  _class_getMethodImplementation, _class_replaceMethod, _class_addMethod, _method_getTypeEncoding, _sel_registerName,
  _objc_alloc, _objc_alloc_init, _objc_opt_class, _objc_opt_isKindOfClass, _objc_opt_self, _objc_enumerationMutation,
  _objc_autoreleasePoolPush, _objc_autoreleasePoolPop, _objc_retain, _objc_release, _objc_autorelease, _objc_retainBlock,
  _objc_storeStrong, _objc_retainAutorelease, _objc_autoreleaseReturnValue, _objc_retainAutoreleaseReturnValue,
  _objc_retainAutoreleasedReturnValue, _objc_unsafeClaimAutoreleasedReturnValue, _objc_claimAutoreleasedReturnValue,
  _objc_getProperty, _objc_setProperty_atomic, _objc_setProperty_nonatomic, _objc_setProperty_nonatomic_copy,
  _objc_setProperty_atomic_copy, __objc_empty_cache" "NSObject"
tbd CoreFoundation /System/Library/Frameworks/CoreFoundation.framework/CoreFoundation \
  "___CFConstantStringClassReference, ___NSDictionary0__" "NSDictionary, NSMutableDictionary, NSURL"
tbd Foundation /System/Library/Frameworks/Foundation.framework/Foundation "" "NSString, NSFileManager, NSLock, NSCharacterSet"
tbd UIKit /System/Library/Frameworks/UIKit.framework/UIKit "" "UIView, UIColor, UILabel, UIActivityIndicatorView, UINavigationController"
tbd UTI /System/Library/Frameworks/UniformTypeIdentifiers.framework/UniformTypeIdentifiers "" "UTType"
"$B/clang" -target arm64-apple-ios16.0 -Os -Wall -Werror -fobjc-arc -fblocks -fno-stack-protector -fvisibility=hidden \
  -nostdinc -isystem guest/airdrop/sdk16 -c guest/airdrop/AirDrop.m -o "$O/airdrop.o"
"$B/ld64.lld" -arch arm64 -dylib -platform_version ios 16.0 16.0 -no_adhoc_codesign -headerpad 0x100 \
  -fixup_chains -init_offsets -install_name /usr/libexec/idroid-airdrop16.dylib \
  "$O/airdrop.o" "$O"/*.tbd -o "$T"
python3 scripts/arm64e-macho.py "$T"
python3 scripts/sign-macho.py "$T" dev.idroid.airdrop16 guest/panel/parallax16-entitlements.plist
chmod 755 "$T"
mv "$T" "$O/idroid-airdrop16.dylib"
ls -l "$O/idroid-airdrop16.dylib"
