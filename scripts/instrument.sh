#!/usr/bin/env bash
# Instala e executa os testes instrumentados direto pelo ADB, sem o Gradle. Uso: scripts/instrument.sh <serial> <saida.txt>
# Alternativa a connectedDebugAndroidTest para aparelhos lentos ou que o plugin Android não reconhece.
set -uo pipefail
cd "$(dirname "$0")/.."
adb="${ANDROID_HOME:-/opt/android-sdk}/platform-tools/adb"
apk=engine/build/outputs/apk/androidTest/debug/engine-debug-androidTest.apk
"$adb" -s "$1" install -r -t "$apk" > /dev/null || exit 1
runner=$("$adb" -s "$1" shell pm list instrumentation | tr -d '\r' | sed -n 's/^instrumentation:\(com\.elonext\.poco\.engine[^ ]*\) .*/\1/p' | head -1)
{
  echo "api $("$adb" -s "$1" shell getprop ro.build.version.sdk | tr -d '\r') $("$adb" -s "$1" shell getprop ro.product.cpu.abi | tr -d '\r') commit $(git rev-parse --short HEAD) $runner"
  "$adb" -s "$1" shell am instrument -w "$runner" | tr -d '\r'
} | tee "$2"
grep -q '^OK (' "$2"
