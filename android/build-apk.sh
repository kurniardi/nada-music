#!/bin/sh
# Build the Android debug APK the safe way: a clean Gradle build, then check it.
#
# Why clean: running `assembleDebug` on top of a previous build once produced an ~86 MB
# APK with ~40 MB of trailing junk (its zip held only ~46 MB), and trailing data can make
# APK signature verification fail, so it won't install. A healthy APK is ~44-47 MB: mostly
# the ~43 MB libytm_rs.so plus the dex.
#
# Build the native library first (android/cargo-android.sh build --release), then run this.
# Needs Gradle on PATH and the Android SDK (ANDROID_HOME or ANDROID_SDK_ROOT).
set -eu

dir=$(dirname "$0")
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$sdk" ] || { echo "set ANDROID_HOME or ANDROID_SDK_ROOT to your Android SDK" >&2; exit 1; }

ANDROID_HOME="$sdk" ANDROID_SDK_ROOT="$sdk" gradle -p "$dir" :app:clean :app:assembleDebug --console=plain

apk="$dir/app/build/outputs/apk/debug/nada-debug.apk"
[ -f "$apk" ] || { echo "no APK at $apk" >&2; exit 1; }

# A build much bigger than the native library is cruft, not content.
size=$(wc -c < "$apk")
if [ "$size" -gt 60000000 ]; then
  echo "APK is $size bytes, far over the native library: looks like build cruft, not a clean APK." >&2
  echo "Run this script again (it cleans first); don't ship the current one." >&2
  exit 1
fi

# The signature must verify, or Android refuses to install it.
apksigner=$(ls "$sdk"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)
[ -n "$apksigner" ] || apksigner=$(ls "$sdk"/build-tools/*/apksigner.bat 2>/dev/null | sort -V | tail -1 || true)
if [ -n "$apksigner" ]; then
  "$apksigner" verify "$apk" >/dev/null || { echo "APK signature does not verify: $apk" >&2; exit 1; }
  echo "OK: $apk ($size bytes), signature verifies."
else
  echo "OK: $apk ($size bytes). apksigner not found, signature not checked." >&2
fi
