#!/bin/bash
# Build libs/arm64-v8a/libjukeviz.so: projectM (cloned and built here on first run) plus the JNI glue.
# Needs the Android NDK, cmake and ninja. The built library is checked in, so ../build.sh works without them.
set -euo pipefail
cd "$(dirname "$0")"
NDK=${ANDROID_NDK:-$(ls -d ~/Android/Sdk/ndk/* | tail -1)}
PM=${PROJECTM_SRC:-~/src/projectm}
PM_REV=9e26f5b   # projectM master, 2026-11-07
BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
if [ ! -d "$PM" ]; then
    git clone https://github.com/projectM-visualizer/projectm.git "$PM"
    git -C "$PM" checkout -q $PM_REV && git -C "$PM" submodule update --init --recursive
fi
if [ ! -f "$PM/install-android/lib/libprojectM-4.a" ]; then
    cmake -S "$PM" -B "$PM/build-android" -G Ninja -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
        -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
        -DBUILD_SHARED_LIBS=OFF -DENABLE_SYSTEM_PROJECTM_EVAL=OFF -DCMAKE_INSTALL_PREFIX="$PM/install-android"
    cmake --build "$PM/build-android" && cmake --install "$PM/build-android"
fi
mkdir -p ../libs/arm64-v8a
$BIN/aarch64-linux-android29-clang++ -shared -fPIC -O2 -std=c++17 -static-libstdc++ -DPROJECTM_STATIC_DEFINE \
    -I "$PM/install-android/include" milk.cpp -o ../libs/arm64-v8a/libjukeviz.so \
    -Wl,--whole-archive "$PM/install-android/lib/libprojectM-4.a" -Wl,--no-whole-archive \
    $(find "$PM/build-android/vendor" -name '*.a') \
    -lGLESv3 -lEGL -llog -landroid -Wl,--gc-sections -Wl,-z,max-page-size=16384
$BIN/llvm-strip --strip-unneeded ../libs/arm64-v8a/libjukeviz.so
ls -l ../libs/arm64-v8a/libjukeviz.so
