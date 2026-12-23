#!/usr/bin/env bash
# Instala e executa os testes instrumentados direto pelo ADB. Uso: scripts/instrument.sh <serial> <saida.txt>
# Serve para aparelhos lentos ou que o plugin Android não reconhece como compatíveis.
set -uo pipefail
cd "$(dirname "$0")/.."
adb=("${ANDROID_HOME:-/opt/android-sdk}/platform-tools/adb" -s "$1")
runner=com.elonext.poco.engine.test/androidx.test.runner.AndroidJUnitRunner
"${adb[@]}" install -r -t engine/build/outputs/apk/androidTest/debug/engine-debug-androidTest.apk > /dev/null || exit 1
prop() { "${adb[@]}" shell getprop "$1" | tr -d '\r'; }
"${adb[@]}" logcat -c
{
  echo "api $(prop ro.build.version.sdk) abi $(prop ro.product.cpu.abi) modelo $(prop ro.product.model) commit $(git describe --always --dirty)"
  "${adb[@]}" shell am instrument -w -r "$runner" | tr -d '\r' | awk '
    /INSTRUMENTATION_STATUS: test=/ { sub(/.*test=/, ""); test = $0 }
    /INSTRUMENTATION_STATUS_CODE: 0$/ { print "PASS", test }
    /INSTRUMENTATION_STATUS_CODE: -[12]$/ { print "FAIL", test }
    /INSTRUMENTATION_STATUS_CODE: -[34]$/ { print "SKIP", test }
    /AssertionError|Exception:/ && !seen[$0]++ { print "  " $0 }
    /^OK \(|^Tests run/ { print }'
  "${adb[@]}" logcat -d -s PocoEngineTest | tr -d '\r' | sed -n 's/.*\(FD engine=.*\)/\1/p'
} | tee "$2"
grep -q '^OK (' "$2" && ! grep -qE '^(FAIL|SKIP)' "$2"
