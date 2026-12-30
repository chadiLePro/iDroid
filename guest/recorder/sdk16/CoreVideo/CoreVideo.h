// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <CoreFoundation/CoreFoundation.h>
#include <MacTypes.h>
typedef struct __CVBuffer* CVPixelBufferRef;
enum { kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange = '420v' };
enum { kCVPixelBufferLock_ReadOnly = 1 };
extern const CFStringRef kCVPixelBufferPixelFormatTypeKey, kCVPixelBufferWidthKey, kCVPixelBufferHeightKey,
    kCVPixelBufferIOSurfacePropertiesKey, kCVImageBufferColorPrimariesKey, kCVImageBufferTransferFunctionKey,
    kCVImageBufferYCbCrMatrixKey;
OSType CVPixelBufferGetPixelFormatType(CVPixelBufferRef);
size_t CVPixelBufferGetWidth(CVPixelBufferRef);
size_t CVPixelBufferGetHeight(CVPixelBufferRef);
int32_t CVPixelBufferLockBaseAddress(CVPixelBufferRef, uint64_t);
int32_t CVPixelBufferUnlockBaseAddress(CVPixelBufferRef, uint64_t);
void* CVPixelBufferGetBaseAddressOfPlane(CVPixelBufferRef, size_t);
size_t CVPixelBufferGetBytesPerRowOfPlane(CVPixelBufferRef, size_t);
CFTypeRef CVBufferCopyAttachment(CVPixelBufferRef, CFStringRef, uint32_t*);
