// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <CoreMedia/CoreMedia.h>
typedef uint32_t VTEncodeInfoFlags;
enum { kVTEncodeInfo_Asynchronous = 1 };
enum {
  kVTPropertyNotSupportedErr = -12900,
  kVTParameterErr = -12902,
  kVTInvalidSessionErr = -12903,
  kVTVideoEncoderMalfunctionErr = -12912,
  kVTVideoEncoderNotAvailableNowErr = -12915,
};
extern const CFStringRef kVTEncodeFrameOptionKey_ForceKeyFrame, kVTPropertyReadWriteStatusKey,
    kVTPropertyReadWriteStatus_ReadWrite, kVTCompressionPropertyKey_AverageBitRate,
    kVTCompressionPropertyKey_ExpectedFrameRate, kVTCompressionPropertyKey_RealTime,
    kVTCompressionPropertyKey_ProfileLevel, kVTCompressionPropertyKey_AllowFrameReordering,
    kVTCompressionPropertyKey_MaxKeyFrameInterval, kVTCompressionPropertyKey_MaxKeyFrameIntervalDuration,
    kVTCompressionPropertyKey_H264EntropyMode;
