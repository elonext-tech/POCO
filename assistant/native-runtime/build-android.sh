#!/usr/bin/env bash
# Reproducible build of the ARM64 engine binaries packaged in app-android/src/main/jniLibs/arm64-v8a.
# Usage: native-runtime/build-android.sh <llama.cpp checkout at LLAMA_REVISION> <android NDK 27.3.13750724>
set -euo pipefail
LLAMA="$1"; NDK="$2"; HERE="$(cd "$(dirname "$0")" && pwd)"; OUT="$HERE/../app-android/src/main/jniLibs/arm64-v8a"
test "$(git -C "$LLAMA" rev-parse HEAD)" = "$(cat "$HERE/LLAMA_REVISION")"
for v in "libelxengine.so:armv8-a" "libelxengine_i8mm.so:armv8.2-a+dotprod+i8mm"; do
  name=${v%%:*}; arch=${v#*:}; b="$(mktemp -d)"
  cmake -S "$HERE/engine" -B "$b" -G Ninja -DLLAMA_DIR="$LLAMA" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
    -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_CPU_ARM_ARCH="$arch" -DLLAMA_OPENSSL=OFF \
    -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384"
  cmake --build "$b" --target elxengine
  cp "$b/elxengine" "$OUT/$name"
  "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" "$OUT/$name"
done
# The optimized binary must contain i8mm instructions and the baseline none.
od="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-objdump"
test "$("$od" -d "$OUT/libelxengine_i8mm.so" | grep -cE '\s(smmla|ummla|usmmla)\s')" -gt 0
test "$("$od" -d "$OUT/libelxengine.so" | grep -cE '\s(smmla|ummla|usmmla)\s')" -eq 0
# Optional GPU build (T45), off by default: ELX_VULKAN=1 also builds libelxengine_vk.so with the ggml Vulkan backend.
# API 28: vkGetPhysicalDeviceFeatures2 (Vulkan 1.1) is exported by the NDK libvulkan.so only from there; the app runs it
# only on Android 9+. vulkan.hpp is not in the NDK: VULKAN_HPP_DIR points to Vulkan-Headers v1.3.275 (the NDK's version).
# The shader generator builds with the host compiler. Built in the cloud on 2026-12-22; never measured on a GPU (B1).
if [ "${ELX_VULKAN:-0}" = "1" ]; then
  b="$(mktemp -d)"
  cmake -S "$HERE/engine" -B "$b" -G Ninja -DLLAMA_DIR="$LLAMA" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
    -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod -DGGML_VULKAN=ON -DLLAMA_OPENSSL=OFF \
    -DCMAKE_CXX_FLAGS="-isystem ${VULKAN_HPP_DIR:?set VULKAN_HPP_DIR to the vulkan/*.hpp of Vulkan-Headers v1.3.275}" \
    -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384"
  cmake --build "$b" --target elxengine
  cp "$b/elxengine" "$OUT/libelxengine_vk.so"
  "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" "$OUT/libelxengine_vk.so"
fi
(cd "$OUT" && sha256sum libelxengine*.so)
