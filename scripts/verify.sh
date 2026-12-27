#!/usr/bin/env bash
# Regressão completa local. Uso: scripts/verify.sh [--device]
#   --device  inclui os testes instrumentados no aparelho ou emulador conectado por ADB.
set -uo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
OUT=reports/verify; mkdir -p "$OUT"
status=0
step() { # nome, comando...
  local name=$1; shift
  local begin=$SECONDS
  if "$@" > "$OUT/$name.log" 2>&1; then echo "OK    $name ($((SECONDS - begin)) s)"; else echo "FALHA $name ($((SECONDS - begin)) s) -> $OUT/$name.log"; status=1; fi
}
step orquestracao python3 -m unittest discover -s tests/orchestration
step politica python3 -m unittest discover -s tests/policy
step homologacao python3 -m unittest discover -s tests/homologation
step instant-avaliacao python3 -m unittest discover -s tests/instant
step catalogo python3 -m unittest discover -s tests/catalog
step catalogo-reproduzivel python3 tools/catalog/build_catalog.py --check
step nucleo ./gradlew :core:test
step neural-nucleo ./gradlew :neural-core:test
step instant-nucleo ./gradlew :instant-core:test -Ppoco.instant.report=build/instant
step thermal-nucleo ./gradlew :thermal-core:test -Ppoco.thermal.report=build/thermal
step memory-nucleo ./gradlew :memory-core:test -Ppoco.memory.report=build/memory
step android ./gradlew :engine:testDebugUnitTest
step neural-android ./gradlew :neural:testDebugUnitTest
step instant-acuracia grep -Eq "transcrições: (98|99|100)\." reports/instant/evaluation/conjunto-9-primeira-medicao.txt
step instant-android ./gradlew :instant:testDebugUnitTest
step thermal-android ./gradlew :thermal:testDebugUnitTest
step memory-android ./gradlew :memory:testDebugUnitTest
step battery-nucleo ./gradlew :battery-core:test -Ppoco.battery.report=build/battery
step battery-android ./gradlew :battery:testDebugUnitTest
step voice-nucleo ./gradlew :voice-core:test :voice-onnx:test
step voice-android ./gradlew :voice:testDebugUnitTest
step assistente ./gradlew :assistant:intelligence-core:test :assistant:voice-sherpa:test :assistant:onnx-bridge:test :assistant:neural-contract:test
step app ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
step lint ./gradlew :engine:lintRelease :neural:lintRelease :instant:lintRelease :thermal:lintRelease :memory:lintRelease :battery:lintRelease :voice:lintRelease :sample:lintRelease
step aar ./gradlew :engine:assembleRelease :neural:assembleRelease :instant:assembleRelease :thermal:assembleRelease :memory:assembleRelease :battery:assembleRelease :voice:assembleRelease :sample:assembleMinified
step elf-aar python3 tools/native/check_elf.py engine/build/outputs/aar/engine-release.aar
step elf-apk python3 tools/native/check_elf.py sample/build/outputs/apk/minified/sample-minified.apk
step nativo-arm bash tools/native/run_native_tests.sh "$OUT/native.json"
step cadeia-suprimentos python3 tools/security/supply_chain.py
step neural-cadeia-suprimentos python3 tools/security/supply_chain.py --neural
step instant-cadeia-suprimentos python3 tools/security/supply_chain.py --instant
step thermal-cadeia-suprimentos python3 tools/security/supply_chain.py --thermal
step memory-cadeia-suprimentos python3 tools/security/supply_chain.py --memory
step battery-cadeia-suprimentos python3 tools/security/supply_chain.py --battery
step voice-cadeia-suprimentos python3 tools/security/supply_chain.py --voice
step app-cadeia-suprimentos python3 tools/security/supply_chain.py --app
step neural-benchmark python3 tools/report/neural_benchmark.py --check
step instant-benchmark python3 tools/report/instant_benchmark.py --check
step testes python3 tools/report/neural_tests.py --check
step matriz python3 tools/report/matrix.py --check
step instant-compatibilidade python3 tools/report/instant_compat.py --check
if [[ "${1:-}" == "--device" ]]; then
  serial=$("$ANDROID_HOME/platform-tools/adb" devices | awk '$2 == "device" {print $1; exit}')
  step apk-instrumentado ./gradlew -Ppoco.emulator=true :engine:assembleDebugAndroidTest
  step instrumentado bash scripts/instrument.sh "$serial" "$OUT/instrumentado.txt"
fi
exit $status
