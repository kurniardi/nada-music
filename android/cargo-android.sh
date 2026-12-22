#!/bin/sh
# Run a cargo command for Android through cargo-ndk, e.g.
#   android/cargo-android.sh check
#   ABI=arm64-v8a android/cargo-android.sh build --release
# Needs ANDROID_NDK_HOME, the Rust Android targets and cargo-ndk.
set -eu

ABI="${ABI:-x86_64}"   # x86_64 = emulator, arm64-v8a = phones
API="${API:-26}"
case "$ABI" in
  x86_64) TRIPLE=x86_64-linux-android ;;
  arm64-v8a) TRIPLE=aarch64-linux-android ;;
  *) echo "unsupported ABI: $ABI" >&2; exit 1 ;;
esac

NDK=$(printf '%s' "$ANDROID_NDK_HOME" | tr '\\' '/')
LLVM=$(echo "$NDK"/toolchains/llvm/prebuilt/*)
CLANG_RES=$(echo "$LLVM"/lib/clang/*)

JNI="$(dirname "$0")/app/src/main/jniLibs/$ABI"

# rquickjs has no prebuilt bindings for Android, so bindgen runs. cargo-ndk sets
# BINDGEN_EXTRA_CLANG_ARGS_<triple_with_underscores> without the compiler's own
# headers or an API level, and NDK r30 rejects an unversioned target. bindgen
# reads the hyphenated name first and cargo-ndk leaves it alone.
# Only a build leaves a library to copy into the Gradle project (the path has no spaces
# to split on beyond the script's own folder, which must not have any).
OUT=""
[ "${1:-}" = build ] && OUT="-o $(dirname "$0")/app/src/main/jniLibs"
export LIBCLANG_PATH="$LLVM/bin"
# The C++ parts (openh264) take libc++ inside the library, where the linker keeps only
# what they use, rather than as a 9 MB libc++_shared.so beside it in the APK.
export CXXSTDLIB=c++_static
env "BINDGEN_EXTRA_CLANG_ARGS_$TRIPLE=--sysroot=$LLVM/sysroot -resource-dir=$CLANG_RES -D__ANDROID_MIN_SDK_VERSION__=$API -D__ANDROID_API__=$API" \
  cargo ndk -t "$ABI" -P "$API" $OUT "$@"

# After a build: what the APK needs beside the library itself.
if [ -f "$JNI/libytm_rs.so" ]; then
  rm -f "$JNI/libc++_shared.so"
  # A debug build is ~1 GB with its symbols, too big to install; target/ keeps the unstripped one.
  "$LLVM/bin/llvm-strip" --strip-debug "$JNI/libytm_rs.so"
fi
