#!/usr/bin/env bash
# Uso: run_native_tests.sh [resultado.json]
# Testes nativos: executáveis estáticos do NDK sob qemu-user + ASan/UBSan no host.
set -uo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${1:-}
SDK=${ANDROID_HOME:-/opt/android-sdk}
NDK=${ANDROID_NDK_HOME:-$SDK/ndk/28.2.13676358}
CMAKE_DIR=${POCO_CMAKE_BIN:-$SDK/cmake/3.31.6/bin}
WORK=${POCO_NATIVE_WORK:-${TMPDIR:-/tmp}/poco-native-tests}
LLVM=$NDK/toolchains/llvm/prebuilt/linux-x86_64
export PATH=$CMAKE_DIR:$PATH
mkdir -p "$WORK"
ROWS=()
FAILED=0

record() { # nome abi status detalhe
  printf '%-34s %-12s %-5s %s\n' "$1" "$2" "$3" "$4"
  ROWS+=("$1"$'\t'"$2"$'\t'"$3"$'\t'"$4")
  [ "$3" = PASS ] || [ "$3" = SKIP ] || FAILED=1
}

build() { # abi
  { cmake -S "$ROOT/tests/native" -B "$WORK/$1" -G Ninja -DCMAKE_BUILD_TYPE=Release \
      -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
      -DANDROID_ABI="$1" -DANDROID_PLATFORM=27 &&
    cmake --build "$WORK/$1" --target poco_native_tests; } > "$WORK/$1.log" 2>&1
  local rc=$?
  [ $rc = 0 ] && record build "$1" PASS "" || { record build "$1" FAIL "ver $WORK/$1.log"; tail -20 "$WORK/$1.log" >&2; }
  return $rc
}

# Bits do contrato: NEON0 FP16_1 DOTPROD2 I8MM3 BF16_4 ATOMICS5 SVE6 SVE2_7 SME8
# AES9 PMULL10 SHA1_11 SHA2_12 SHA3_13 SHA512_14 CRC32_15
model() { # abi qemu cpu máscara kernel
  local line rc
  line=$("$2" -cpu "$3" "$WORK/$1/poco_native_tests" --expect "$4" "$5" 2>&1); rc=$?
  line=$(tr '\n' ' ' <<< "$line")
  if [ $rc = 0 ]; then record "$3" "$1" PASS "$line"
  elif [ $rc = 132 ]; then record "$3" "$1" FAIL "SIGILL $line"
  else record "$3" "$1" FAIL "rc=$rc $line"; fi
}

control() { # abi qemu cpu rc-esperado
  local line rc
  line=$( { "$2" -cpu "$3" "$WORK/$1/poco_native_tests" --ungated-dotprod; } 2>&1); rc=$?
  line=$(tr '\n' ' ' <<< "$line")
  [ $rc = "$4" ] && record "ungated-dotprod:$3" "$1" PASS "rc=$rc (esperado $4) $line" ||
    record "ungated-dotprod:$3" "$1" FAIL "rc=$rc, esperado $4 $line"
}

leaks() { # abi regex : instruções opcionais nos objetos de base
  local objs hits
  objs=$(find "$WORK/$1" -name '*.o' \( -name 'cpu_info*' -o -name 'dispatch*' -o -name 'dot_scalar*' \
    -o -name 'text*' -o -path '*cpu_features*' \) | sort)
  [ "$(wc -l <<< "$objs")" -ge 5 ] || { record baseline-leak "$1" FAIL "objetos em falta"; return; }
  # shellcheck disable=SC2086
  hits=$("$LLVM/bin/llvm-objdump" -d --mattr=+all --no-show-raw-insn $objs 2>/dev/null | grep -ciE "$2")
  [ "$hits" = 0 ] && record baseline-leak "$1" PASS "$(wc -l <<< "$objs") objetos, 0 instruções opcionais" ||
    record baseline-leak "$1" FAIL "$hits instruções opcionais"
}

if build arm64-v8a; then
  A="arm64-v8a qemu-aarch64-static"
  model $A cortex-a53    9e01 1
  model $A cortex-a55    9e27 2
  model $A cortex-a72    9e01 1
  model $A cortex-a76    9e27 2
  model $A neoverse-n1   9e27 2
  model $A neoverse-v1   fe7f 2
  model $A a64fx         9e63 1
  model $A max           ffff 2
  control $A cortex-a53 132
  control $A cortex-a76 0
  leaks arm64-v8a '\s(sdot|udot|usdot|smmla|ummla|bfdot|bfmmla|fmlal|ldadd|ldset|ldclr|swp|cas)[a-z]*\s|\s(aes|sha|crc32)[a-z0-9]*\s|\sp?mull2?\s.*1q|\.[48]h,.*fadd'
fi
if build armeabi-v7a; then
  A="armeabi-v7a qemu-arm-static"
  model $A cortex-a7     1 1
  model $A cortex-a15    1 1
  model $A max           9e1f 2
  control $A cortex-a15 132
  control $A max 0
  leaks armeabi-v7a '\b(q[0-9]|d(1[6-9]|2[0-9]|3[01]))\b|\sv(dot|mull|mmla|padd|padal)|\s(aes|sha|crc32)[a-z0-9]*\.'
fi

# Host x86_64: lógica pura e escalar sob ASan/UBSan.
if command -v clang++ > /dev/null; then
  HDR=$WORK/vkhdr; mkdir -p "$HDR"
  ln -sfn "$LLVM/sysroot/usr/include/vulkan" "$HDR/vulkan"
  ln -sfn "$LLVM/sysroot/usr/include/vk_video" "$HDR/vk_video"
  if { cmake -S "$ROOT/tests/native" -B "$WORK/host" -G Ninja -DCMAKE_BUILD_TYPE=Debug \
        -DCMAKE_C_COMPILER=clang -DCMAKE_CXX_COMPILER=clang++ -DPOCO_VULKAN_HEADERS="$HDR" &&
      cmake --build "$WORK/host" --target poco_native_tests poco_vulkan_host; } > "$WORK/host.log" 2>&1; then
    line=$("$WORK/host/poco_native_tests" 2>&1); rc=$?
    [ $rc = 0 ] && record asan-ubsan host-x86_64 PASS "$line" || record asan-ubsan host-x86_64 FAIL "rc=$rc $line"
    VKLIB=$(ldconfig -p | awk '/libvulkan\.so\.1 .*x86-64/ {print $NF; exit}')
    if [ -n "$VKLIB" ]; then
      mkdir -p "$WORK/vklib"; ln -sfn "$VKLIB" "$WORK/vklib/libvulkan.so"
      # Fugas são ignoradas: vêm do driver do host, não da sonda.
      line=$(LD_LIBRARY_PATH="$WORK/vklib" ASAN_OPTIONS=detect_leaks=0 "$WORK/host/poco_vulkan_host" 2>&1); rc=$?
      line=$(sed 's/^---$/ || /' <<< "$line" | tr '\n' ' ')
      [ $rc = 0 ] && record vulkan-probe host-x86_64 PASS "$line" || record vulkan-probe host-x86_64 FAIL "rc=$rc $line"
    else
      record vulkan-probe host-x86_64 SKIP "sem loader Vulkan no host"
    fi
  else
    record build host-x86_64 FAIL "ver $WORK/host.log"; tail -20 "$WORK/host.log" >&2
  fi
else
  record asan-ubsan host-x86_64 SKIP "clang++ ausente"
fi

if [ -n "$OUT" ]; then
  mkdir -p "$(dirname "$OUT")"
  printf '%s\n' "${ROWS[@]}" | python3 -c '
import json, re, sys
rows = []
for raw in sys.stdin:
    name, abi, status, detail = raw.rstrip("\n").split("\t", 3)
    rows.append({"name": name, "abi": abi, "status": status, "detail": detail.strip(),
                 "values": dict(re.findall(r"(\w+)=(0x[0-9a-f]+|\d+)\b", detail))
                 if detail.startswith("arch=") else {}})
json.dump({"passed": all(r["status"] in ("PASS", "SKIP") for r in rows), "results": rows},
          open(sys.argv[1], "w"), indent=2, ensure_ascii=False)' "$OUT"
fi
[ $FAILED = 0 ] && echo "RESULTADO: PASS" || echo "RESULTADO: FAIL"
exit $FAILED
