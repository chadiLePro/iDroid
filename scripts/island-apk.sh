#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds the app's Java and resources (app/) as scripts/build-apk.sh does, and takes every
# native library and asset from a released APK of the same version, so that the parts built
# on a Mac (the guest's, the Metal bundle) need not be built again. For a change to the app
# alone, such as the Dynamic Island option.
#   scripts/island-apk.sh RELEASE.apk   ->  build/apk/idroid-island.apk
set -e
cd "$(dirname "$0")/.."
REL="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
[ -f "$REL" ] || { echo "usage: $0 RELEASE.apk" >&2; exit 1; }
SDK="${ANDROID_HOME:-$HOME/dev/env/android-sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/android-37.0/android.jar"
[ -f "$JAR" ] || JAR="$SDK/platforms/android-37/android.jar"
[ -f "$JAR" ] || { echo "Install Android SDK Platform 37" >&2; exit 1; }
VERSION_NAME="${VERSION_NAME:-$(git describe --tags --match 'v[0-9]*' 2>/dev/null | sed 's/^v//')-island}"
VERSION_CODE="${VERSION_CODE:-$(git rev-list --count HEAD 2>/dev/null || echo 1)}"
O=build/apk
rm -rf "$O" && mkdir -p "$O/classes" "$O/dex" "$O/gen" "$O/rel"
"$BT/aapt2" compile --dir app/res -o "$O/res.zip"
"$BT/aapt2" link --debug-mode -o "$O/base.apk" -I "$JAR" --manifest app/AndroidManifest.xml --java "$O/gen" \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" "$O/res.zip"
javac --release 8 -Xlint:-options -cp "$JAR" -d "$O/classes" $(find app/src "$O/gen" -name '*.java')
find "$O/classes" -name '*.class' > "$O/dex-args.txt"
"$BT/d8" --lib "$JAR" --min-api 26 --output "$O/dex" "@$O/dex-args.txt"
(cd "$O/dex" && zip -q -j ../base.apk classes.dex)
(cd "$O/rel" && unzip -q "$REL" 'lib/*' 'assets/*')
[ -f "$O/rel/lib/arm64-v8a/libikernel.so" ] || { echo "no libikernel.so in $1" >&2; exit 1; }
# A GPU library built here (scripts/build-gpu.sh lib) takes the release's place, with its helper.
if [ -f build/gpu/dist/lib/libreims_vgpu.so ]; then
  cp build/gpu/dist/lib/libreims_vgpu.so "$O/rel/lib/arm64-v8a/libreims_vgpu.so"
  cp build/gpu/dist/bin/reims-vgpu-compile "$O/rel/lib/arm64-v8a/libreims_vgpu_compile.so"
  echo "island-apk.sh: GPU library built from gpu/patches"
fi
(cd "$O/rel" && zip -q -r ../base.apk lib assets)
"$BT/zipalign" -f 4 "$O/base.apk" "$O/aligned.apk"
# A fixed debug key, kept in the repository, so that each build installs over the last.
KS=scripts/island-debug.keystore
[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias debug -keyalg RSA \
  -keysize 2048 -validity 10000 -dname "CN=iDroid debug" >/dev/null 2>&1
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --out "$O/idroid-island.apk" "$O/aligned.apk"
ls -l "$O/idroid-island.apk"
echo "island-apk.sh: version $VERSION_NAME ($VERSION_CODE)"
