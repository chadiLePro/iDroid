// SPDX-License-Identifier: GPL-3.0-or-later

// iOS 16's H.264 encoder, in the slot VideoToolbox has for H264H7.videoencoder, which the phone's
// firmware does not carry. Every process that looks for encoders loads it and calls
// H264H7EncoderRegister(), and it is registered in every one: apps and replayd (Control Center's
// screen recording) have mediaserverd encode for them, but AVAssetWriter first looks for the codec
// in its own process's list, and refuses to start without it. The list leaves out an encoder with
// no identifier. ikernel opens the app's encoder for mediaserverd alone (open_camera), so a session
// kept in any other process still finds none. The camera's provider registers the same encoder
// without the settings AVAssetWriter checks for; this one is rated above it.
#include <CoreMedia/CoreMedia.h>

void registerVideoEncoder(OSType codec, const void* identifier);

__attribute__((visibility("default"))) void H264H7EncoderRegister(void) {
  registerVideoEncoder(kCMVideoCodecType_H264, CFSTR("dev.idroid.videoencoder.avc"));
}
