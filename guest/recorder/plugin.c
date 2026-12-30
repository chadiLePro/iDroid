// SPDX-License-Identifier: GPL-3.0-or-later

// iOS 16's H.264 encoder, in the slot VideoToolbox has for H264H7.videoencoder, which the phone's
// firmware does not carry. Every process that looks for encoders loads it and calls
// H264H7EncoderRegister(). Apps and replayd (Control Center's screen recording) have mediaserverd
// encode for them, and ikernel opens the app's encoder for mediaserverd alone (open_camera), so
// only there is there one to register. The camera's provider registers the same one without the
// settings AVAssetWriter checks for; this one is rated above it, and it stays as the next choice.
#include <stdlib.h>
#include <string.h>

#include <CoreMedia/CoreMedia.h>

void registerVideoEncoder(OSType codec, const void* identifier);

__attribute__((visibility("default"))) void H264H7EncoderRegister(void) {
  const char* prog = getprogname();
  if (prog && !strcmp(prog, "mediaserverd")) registerVideoEncoder(kCMVideoCodecType_H264, 0);
}
