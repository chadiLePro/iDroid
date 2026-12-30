// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <CoreVideo/CoreVideo.h>
typedef struct { int64_t value; int32_t timescale; uint32_t flags; int64_t epoch; } CMTime;
typedef struct { CMTime duration, presentationTimeStamp, decodeTimeStamp; } CMSampleTimingInfo;
typedef struct { int32_t width, height; } CMVideoDimensions;
typedef const struct opaqueCMFormatDescription* CMVideoFormatDescriptionRef;
typedef struct OpaqueCMBlockBuffer* CMBlockBufferRef;
typedef struct opaqueCMSampleBuffer* CMSampleBufferRef;
typedef uint32_t CMVideoCodecType;
enum { kCMVideoCodecType_H264 = 'avc1', kCMVideoCodecType_HEVC = 'hvc1' };
extern const CMTime kCMTimeInvalid;
extern const CFStringRef kCMSampleAttachmentKey_NotSync, kCMSampleAttachmentKey_DependsOnOthers,
    kCMFormatDescriptionExtension_ColorPrimaries, kCMFormatDescriptionExtension_TransferFunction,
    kCMFormatDescriptionExtension_YCbCrMatrix;
CFDictionaryRef CMFormatDescriptionGetExtensions(CMVideoFormatDescriptionRef);
OSStatus CMVideoFormatDescriptionCreate(CFAllocatorRef, CMVideoCodecType, int32_t, int32_t, CFDictionaryRef,
                                        CMVideoFormatDescriptionRef*);
OSStatus CMVideoFormatDescriptionCreateFromH264ParameterSets(CFAllocatorRef, size_t, const uint8_t* const*,
                                                             const size_t*, int, CMVideoFormatDescriptionRef*);
OSStatus CMVideoFormatDescriptionCreateFromHEVCParameterSets(CFAllocatorRef, size_t, const uint8_t* const*,
                                                             const size_t*, int, CFDictionaryRef,
                                                             CMVideoFormatDescriptionRef*);
OSStatus CMBlockBufferCreateEmpty(CFAllocatorRef, uint32_t, uint32_t, CMBlockBufferRef*);
size_t CMBlockBufferGetDataLength(CMBlockBufferRef);
OSStatus CMBlockBufferAppendMemoryBlock(CMBlockBufferRef, void*, size_t, CFAllocatorRef, const void*, size_t, size_t,
                                        uint32_t);
OSStatus CMBlockBufferReplaceDataBytes(const void*, CMBlockBufferRef, size_t, size_t);
OSStatus CMBlockBufferFillDataBytes(char, CMBlockBufferRef, size_t, size_t);
OSStatus CMSampleBufferCreateReady(CFAllocatorRef, CMBlockBufferRef, CMVideoFormatDescriptionRef, CFIndex, CFIndex,
                                   const CMSampleTimingInfo*, CFIndex, const size_t*, CMSampleBufferRef*);
CFArrayRef CMSampleBufferGetSampleAttachmentsArray(CMSampleBufferRef, Boolean);
