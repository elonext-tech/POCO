#!/usr/bin/env bash
# Reproducible build of libelxort.so (JNI bridge to the ONNX Runtime C API, ADR-021) for arm64-v8a.
# It links against the libonnxruntime.so 1.28.2 already packaged for sherpa-onnx: no second runtime.
# Usage: native-runtime/build-ort-jni.sh <android NDK 27.3.13750724>
set -euo pipefail
NDK="$1"; HERE="$(cd "$(dirname "$0")" && pwd)"; ROOT="$HERE/.."; OUT="$ROOT/app-android/src/main/jniLibs/arm64-v8a"
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
"$TC/aarch64-linux-android26-clang" -shared -fPIC -O2 -Wall -Wextra -Werror -fvisibility=hidden \
  -I"$ROOT/third_party/onnxruntime/include" "$HERE/ort/elxort_jni.c" \
  -L"$OUT" -l:libonnxruntime.so -llog \
  -Wl,-z,max-page-size=16384 -Wl,--build-id=none -Wl,-soname,libelxort.so -o "$OUT/libelxort.so"
"$TC/llvm-strip" --strip-unneeded "$OUT/libelxort.so"
"$TC/llvm-readelf" -d "$OUT/libelxort.so" | grep NEEDED
"$TC/llvm-readelf" -l "$OUT/libelxort.so" | awk '/LOAD/{print $NF}' | sort -u
(cd "$OUT" && sha256sum libelxort.so)
