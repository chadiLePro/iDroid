#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds iOS 16's H264H7.videoencoder (guest/recorder/plugin.c and guest/camera/encoder.m), which
# VideoToolbox loads by itself, into build/guest-recorder16, ad hoc signed. It needs the NDK's clang
# and ld64.lld, not a Mac: what it uses of iOS is declared in guest/recorder/sdk16. It is put in its
# place only once it is signed.
set -eu
cd "$(dirname "$0")/.."
B="${LLVM_BIN:-$(ls -d "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin)}"
O=build/guest-recorder16
mkdir -p "$O/obj"
T="$O/obj/recorder.new"
tbd() {  # FILE INSTALL-NAME "SYMBOLS" "CLASSES"
  printf -- "--- !tapi-tbd\ntbd-version: 4\ntargets: [ arm64-ios ]\ninstall-name: '%s'\nexports:\n  - targets: [ arm64-ios ]\n    symbols: [ %s ]\n    objc-classes: [ %s ]\n...\n" \
    "$2" "$3" "$4" > "$O/obj/$1.tbd"
}
F=/System/Library/Frameworks
tbd System /usr/lib/libSystem.B.dylib "_open, _close, _read, _send, _setsockopt, _shutdown, _malloc, _free, _bzero,
  _getprogname, _strcmp, _memcpy, _memset, ___error, _dlsym, _dispatch_async, _dispatch_sync, _dispatch_release,
  _dispatch_queue_create, _dispatch_semaphore_create, _dispatch_semaphore_wait, _dispatch_semaphore_signal,
  __NSConcreteStackBlock, __NSConcreteGlobalBlock, __Block_object_assign, __Block_object_dispose, dyld_stub_binder" ""
tbd objc /usr/lib/libobjc.A.dylib "_objc_msgSend, _objc_autoreleasePoolPush, _objc_autoreleasePoolPop, _objc_retain,
  _objc_release, _objc_opt_class" "NSObject"
tbd CoreFoundation "$F/CoreFoundation.framework/CoreFoundation" "___CFConstantStringClassReference, ___NSDictionary0__,
  _CFRetain, _CFRelease, _CFEqual, _CFGetTypeID, _CFNumberGetTypeID, _CFStringGetTypeID, _CFNumberCreate,
  _CFDictionarySetValue, _CFArrayGetValueAtIndex, _kCFBooleanTrue, _kCFBooleanFalse" \
  "NSDictionary, NSMutableDictionary, NSMutableData"
tbd Foundation "$F/Foundation.framework/Foundation" "" "NSString, NSNumber"
tbd CoreMedia "$F/CoreMedia.framework/CoreMedia" "_CMBaseObjectGetDerivedStorage, _CMDerivedObjectCreate,
  _CMBlockBufferCreateEmpty, _CMBlockBufferGetDataLength, _CMBlockBufferAppendMemoryBlock, _CMBlockBufferReplaceDataBytes,
  _CMBlockBufferFillDataBytes, _CMSampleBufferCreateReady, _CMSampleBufferGetSampleAttachmentsArray,
  _CMFormatDescriptionGetExtensions, _CMVideoFormatDescriptionCreate, _CMVideoFormatDescriptionCreateFromH264ParameterSets,
  _CMVideoFormatDescriptionCreateFromHEVCParameterSets, _kCMTimeInvalid, _kCMSampleAttachmentKey_NotSync,
  _kCMSampleAttachmentKey_DependsOnOthers, _kCMFormatDescriptionExtension_ColorPrimaries,
  _kCMFormatDescriptionExtension_TransferFunction, _kCMFormatDescriptionExtension_YCbCrMatrix" ""
tbd CoreVideo "$F/CoreVideo.framework/CoreVideo" "_CVPixelBufferGetPixelFormatType, _CVPixelBufferGetWidth,
  _CVPixelBufferGetHeight, _CVPixelBufferLockBaseAddress, _CVPixelBufferUnlockBaseAddress,
  _CVPixelBufferGetBaseAddressOfPlane, _CVPixelBufferGetBytesPerRowOfPlane, _CVBufferCopyAttachment,
  _kCVPixelBufferPixelFormatTypeKey, _kCVPixelBufferWidthKey, _kCVPixelBufferHeightKey,
  _kCVPixelBufferIOSurfacePropertiesKey, _kCVImageBufferColorPrimariesKey, _kCVImageBufferTransferFunctionKey,
  _kCVImageBufferYCbCrMatrixKey" ""
tbd VideoToolbox "$F/VideoToolbox.framework/VideoToolbox" "_kVTEncodeFrameOptionKey_ForceKeyFrame,
  _kVTPropertyReadWriteStatusKey, _kVTPropertyReadWriteStatus_ReadWrite, _kVTCompressionPropertyKey_AverageBitRate,
  _kVTCompressionPropertyKey_ExpectedFrameRate, _kVTCompressionPropertyKey_RealTime,
  _kVTCompressionPropertyKey_ProfileLevel, _kVTCompressionPropertyKey_AllowFrameReordering,
  _kVTCompressionPropertyKey_MaxKeyFrameInterval, _kVTCompressionPropertyKey_MaxKeyFrameIntervalDuration,
  _kVTCompressionPropertyKey_H264EntropyMode" ""
cc() {
  "$B/clang" -target arm64-apple-ios16.0 -Os -Wall -Werror -fno-stack-protector -fvisibility=hidden \
    -nostdlibinc -isystem guest/recorder/sdk16 "$@"
}
cc -c guest/recorder/plugin.c -o "$O/obj/plugin.o"
cc -fno-objc-arc -fblocks -DIDROID_RECORDER -c guest/camera/encoder.m -o "$O/obj/encoder.o"
"$B/ld64.lld" -arch arm64 -dylib -platform_version ios 16.0 16.0 -no_adhoc_codesign -headerpad 0x100 \
  -fixup_chains -init_offsets -install_name /System/Library/VideoEncoders/H264H7.videoencoder \
  "$O/obj/plugin.o" "$O/obj/encoder.o" "$O"/obj/*.tbd -o "$T"
python3 scripts/arm64e-macho.py "$T"
python3 scripts/sign-macho.py "$T" dev.idroid.recorder16 guest/panel/parallax16-entitlements.plist
chmod 755 "$T"
mv "$T" "$O/H264H7.videoencoder"
ls -l "$O/H264H7.videoencoder"
