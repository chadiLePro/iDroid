#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds iOS 16's idroid-cellular (guest/cellular/idroid-cellular16.c) and idroid-commcenter
# (idroid-commcenter16.m) into build/guest-cellular16, ad hoc signed with their entitlements. It
# needs the NDK's clang and ld64.lld, not a Mac. Each is put in its place only once it is signed.
set -eu
cd "$(dirname "$0")/.."
B="${LLVM_BIN:-$(ls -d "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin)}"
O=build/guest-cellular16
mkdir -p "$O"
T="$O/idroid-cellular.new"
N="$O/idroid-commcenter.new"
trap 'rm -f "$T" "$N" "$O"/*.o "$O"/*.tbd' EXIT
cat > "$O/libSystem.tbd" <<'TBD'
--- !tapi-tbd
tbd-version:     4
targets:         [ arm64-ios ]
install-name:    '/usr/lib/libSystem.B.dylib'
exports:
  - targets:         [ arm64-ios ]
    symbols:         [ _sysctlbyname, _bootstrap_look_up, _bootstrap_port, _mach_msg, _mach_port_deallocate,
                       _mach_task_self_, _sleep, _write, ___error, _memset, _memcpy, _bzero, dyld_stub_binder ]
...
TBD
"$B/clang" -target arm64-apple-ios16.0 -O2 -Wall -Wextra -Werror -ffreestanding -fno-stack-protector \
  -c guest/cellular/idroid-cellular16.c -o "$O/main.o"
"$B/ld64.lld" -arch arm64 -platform_version ios 16.0 16.0 -no_adhoc_codesign -headerpad 0x100 -e _main \
  "$O/main.o" "$O/libSystem.tbd" -o "$T"
python3 scripts/sign-macho.py "$T" dev.idroid.cellular guest/cellular/cellular16-entitlements.plist
chmod 755 "$T"

tbd() {  # FILE INSTALL-NAME "SYMBOLS" "CLASSES"
  printf -- "--- !tapi-tbd\ntbd-version: 4\ntargets: [ arm64-ios ]\ninstall-name: '%s'\nexports:\n  - targets: [ arm64-ios ]\n    symbols: [ %s ]\n    objc-classes: [ %s ]\n...\n" \
    "$2" "$3" "$4" > "$O/$1.tbd"
}
tbd System /usr/lib/libSystem.B.dylib "_sysctlbyname, _dlopen, _proc_pidpath, ___error, _sleep, _usleep, _unlink, _strcmp, _dprintf, _free,
  _pthread_create, _dispatch_main, _notify_register_dispatch, _notify_get_state, _dispatch_queue_create, _dispatch_async, _os_unfair_lock_lock, _os_unfair_lock_unlock, __NSConcreteGlobalBlock,
  __NSConcreteStackBlock, __Block_object_assign, __Block_object_dispose, _memset, _memcpy, _bzero, dyld_stub_binder,
  _xpc_connection_create_mach_service, _xpc_connection_set_event_handler, _xpc_connection_resume,
  _xpc_connection_get_pid, _xpc_connection_send_message, _xpc_get_type, __xpc_type_connection, __xpc_type_dictionary,
  __xpc_type_bool, _xpc_dictionary_create_reply, _xpc_dictionary_get_value, _xpc_dictionary_get_string,
  _xpc_dictionary_get_int64, _xpc_bool_get_value, _xpc_dictionary_set_bool, _xpc_dictionary_set_int64, _xpc_release" ""
tbd objc /usr/lib/libobjc.A.dylib "_objc_msgSend, _objc_msgSendSuper2, _objc_getClass, _objc_getProtocol, _objc_autoreleasePoolPush,
  _objc_autoreleasePoolPop, _sel_getName, _class_addMethod, _class_respondsToSelector, _protocol_copyProtocolList, _objc_alloc, _objc_alloc_init, _objc_retain, _objc_release, _objc_autorelease,
  _protocol_copyMethodDescriptionList, __protocol_getMethodTypeEncoding, __objc_empty_cache" "NSObject"
tbd CoreFoundation /System/Library/Frameworks/CoreFoundation.framework/CoreFoundation \
  "___CFConstantStringClassReference" "NSArray, NSMutableArray, NSDictionary"
tbd Foundation /System/Library/Frameworks/Foundation.framework/Foundation "" \
  "NSString, NSNumber, NSUUID, NSError, NSXPCInterface, NSXPCConnection, NSXPCListener"
"$B/clang" -target arm64-apple-ios16.0 -O2 -Wall -Wextra -Werror -Wno-objc-root-class -Wno-incomplete-implementation \
  -ffreestanding -fno-stack-protector -fblocks -fno-objc-arc \
  -c guest/cellular/idroid-commcenter16.m -o "$O/commcenter.o"
"$B/ld64.lld" -arch arm64 -platform_version ios 16.0 16.0 -no_adhoc_codesign -headerpad 0x100 -e _main \
  "$O/commcenter.o" "$O/System.tbd" "$O/objc.tbd" "$O/CoreFoundation.tbd" "$O/Foundation.tbd" -o "$N"
python3 scripts/sign-macho.py "$N" dev.idroid.commcenter guest/cellular/cellular16-entitlements.plist
chmod 755 "$N"
mv "$T" "$O/idroid-cellular"
mv "$N" "$O/idroid-commcenter"
ls -l "$O/idroid-cellular" "$O/idroid-commcenter"
