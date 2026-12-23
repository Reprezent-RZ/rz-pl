#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${ANDROID_HOME}/ndk/30.0.16248370"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

git clone --depth=1 --branch n9.1 \
    https://github.com/FFmpeg/FFmpeg.git \
    "$WORK/ffmpeg"

cd "$WORK/ffmpeg"

for ABI in armeabi-v7a arm64-v8a x86 x86_64; do
    case "$ABI" in
        armeabi-v7a)
            TARGET=armv7a-linux-androideabi
            ARCH=arm ;;
        arm64-v8a)
            TARGET=aarch64-linux-android
            ARCH=aarch64 ;;
        x86)
            TARGET=i686-linux-android
            ARCH=x86 ;;
        x86_64)
            TARGET=x86_64-linux-android
            ARCH=x86_64 ;;
    esac

    CC="$TOOLCHAIN/${TARGET}23-clang"
    LIBS="$ROOT/app/src/main/jniLibs/$ABI"

    echo "===== RZ PROBE: $ABI ====="

    ./configure \
        --target-os=android \
        --arch="$ARCH" \
        --cc="$CC" \
        --enable-cross-compile \
        --disable-asm \
        --disable-programs \
        --disable-doc \
        --disable-autodetect \
        --disable-everything

    "$CC" -shared -fPIC -O2 \
        -I"$WORK/ffmpeg" \
        "$ROOT/app/src/main/jni/rzprobe/rzprobe.c" \
        -L"$LIBS" \
        -lavformat -lavcodec -lavutil \
        -Wl,--no-undefined \
        -Wl,-soname,librzprobe.so \
        -o "$LIBS/librzprobe.so"

    test -s "$LIBS/librzprobe.so"

    "$TOOLCHAIN/llvm-strip" \
        "$LIBS/librzprobe.so"

    ls -lh "$LIBS/librzprobe.so"
done

echo "===== RZ PROBE BUILD OK ====="
