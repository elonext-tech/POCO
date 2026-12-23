#!/usr/bin/env bash
# Instala e executa os testes instrumentados direto pelo ADB. Uso: scripts/instrument.sh <serial> <saida.txt>
# Serve para aparelhos lentos ou que o plugin Android não reconhece como compatíveis.
set -uo pipefail
cd "$(dirname "$0")/.."
adb=("${ANDROID_HOME:-/opt/android-sdk}/platform-tools/adb" -s "$1")
runner=com.elonext.poco.engine.test/androidx.test.runner.AndroidJUnitRunner
apk=engine/build/outputs/apk/androidTest/debug/engine-debug-androidTest.apk
"${adb[@]}" install -r -t "$apk" > /dev/null || exit 1
# Só o código conta como alteração; relatórios e registro mudam o tempo todo.
source_id() { git log -1 --format=%h -- core engine sample catalog | tr -d "\n"; git diff --quiet HEAD -- core engine sample catalog || echo -n -dirty; }
prop() { "${adb[@]}" shell getprop "$1" | tr -d '\r'; }
# Calculado antes de abrir a saída: gravar no arquivo versionado marcaria o código como alterado.
header="api $(prop ro.build.version.sdk) abi $(prop ro.product.cpu.abi) pagina $("${adb[@]}" shell getconf PAGE_SIZE 2> /dev/null | tr -d '\r' | grep -xE '[0-9]+' || echo desconhecida) modelo $(prop ro.product.model) commit $(source_id) apk $(sha256sum < "$apk" | cut -c1-64)"
raw=$(mktemp)
"${adb[@]}" logcat -c
{
  echo "$header"
  "${adb[@]}" shell am instrument -w -r "$runner" | tr -d '\r' | tee "$raw" | awk '
    /INSTRUMENTATION_STATUS: test=/ { sub(/.*test=/, ""); test = $0 }
    /INSTRUMENTATION_STATUS_CODE: 0$/ { print "PASS", test }
    /INSTRUMENTATION_STATUS_CODE: -[12]$/ { print "FAIL", test }
    /INSTRUMENTATION_STATUS_CODE: -[34]$/ { print "SKIP", test }
    /AssertionError|Exception:/ && !seen[$0]++ { print "  " $0 }
    /^OK \(|^Tests run/ { print }'
  "${adb[@]}" logcat -d -s PocoEngineTest | tr -d '\r' | sed -n 's/.*\(FD engine=.*\)/\1/p'
} | tee "$2"
grep -qE '^OK \([1-9][0-9]* tests?\)' "$2" && ! grep -qE '^(FAIL|SKIP)' "$2" && { rm -f "$raw"; exit 0; }
echo "Falhou. Saída completa em $raw" >&2
exit 1
