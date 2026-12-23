#!/usr/bin/env bash
# Instala o neural-sample minificado, roda a prova completa e guarda as medições. Não precisa de root.
# Uso: scripts/neural_sample.sh <serial> <neural-sample.apk> <pasta de saída> [espera máxima em segundos]
set -euo pipefail
adb=("${ANDROID_HOME:-/opt/android-sdk}/platform-tools/adb" -s "$1")
package=${PACKAGE:-com.elonext.poco.neural.diagnostic}   # variante com GPU: PACKAGE=com.elonext.poco.neural.diagnostic.gpu
sustain=${SUSTAIN:-0} round=${ROUND:-0}               # segundos de carga prolongada por motor e número da rodada
mkdir -p "$3"
rm -f "$3"/neural-diagnostics.json "$3"/neural-benchmark.json "$3"/neural-failures.json
"${adb[@]}" install -r "$2" > /dev/null
# Sem isto o Kotlin seria medido ora interpretado, ora compilado.
[[ $("${adb[@]}" shell cmd package compile -m speed -f "$package") == *Success* ]] || { echo "o aplicativo não foi compilado antes da medição"; exit 1; }
"${adb[@]}" shell am force-stop "$package"
"${adb[@]}" shell input keyevent KEYCODE_WAKEUP || true   # o HyperOS pode negar; o aplicativo confere a tela
"${adb[@]}" shell wm dismiss-keyguard || true   # com senha a tela continua bloqueada e o aplicativo recusa a medição
# COLD=1, só em emulador com root: a instalação deixa a biblioteca em cache, então ele é apagado depois dela.
[[ ${COLD:-0} == 0 ]] || { "${adb[@]}" shell "sync; echo 3 > /proc/sys/vm/drop_caches" && echo "cache apagado logo antes de abrir"; }
"${adb[@]}" shell am start -W -n "$package/com.elonext.poco.neural.sample.Homologation" --ei sustain_seconds "$sustain" --ei round "$round" > /dev/null
pid=$("${adb[@]}" shell pidof "$package" | tr -d '\r')
end=$((SECONDS + ${4:-600})) result=
while [[ -z $result ]]; do
  ((SECONDS < end)) || { echo "sem resultado no prazo"; exit 1; }
  [[ $("${adb[@]}" shell pidof "$package" | tr -d '\r') == "$pid" ]] || { echo "o aplicativo caiu"; exit 1; }
  sleep 5
  result=$("${adb[@]}" logcat -d --pid="$pid" -s PocoNeuralSample | tr -d '\r' | sed -nE 's/.*PocoNeuralSample: ((APROVADO|REPROVADO|FALHA).*)/\1/p' | tail -1)
done
"${adb[@]}" logcat -d -v threadtime --pid="$pid" -s PocoNeuralSample:* PocoNeural:* tflite:* litert:* | tr -d '\r' > "$3/logcat-homologation.txt"
# Conforme a versão, o Android procura a tela pelo atalho que a abriu ou pela classe real.
for screen in Homologation NeuralActivity; do
  "${adb[@]}" shell dumpsys activity "$package/com.elonext.poco.neural.sample.$screen" --neural-evidence || true
done | tee "$3/dumpsys.txt" | tr -d '\r' | python3 -c '
import json, re, sys
from pathlib import Path
found = dict(re.findall(r"^\s*POCO_EVIDENCE (\S+) (.+)$", sys.stdin.read(), re.M))
names = ("neural-diagnostics.json", "neural-benchmark.json", "neural-failures.json")
missing = set(names) - found.keys()
if missing: sys.exit(f"o aplicativo não entregou: {sorted(missing)}")
for name in names:
    Path(sys.argv[1], name).write_text(json.dumps(json.loads(found[name]), ensure_ascii=False, indent=1) + "\n", "utf-8")
models = {r["modelId"] for r in json.loads(found["neural-benchmark.json"])}
approved = re.fullmatch(r"APROVADO (\d+) modelos", sys.argv[2])
if not approved or int(approved[1]) != len(models) or not models: sys.exit(f"{sys.argv[2]}; modelos medidos: {len(models)}")
' "$3" "$result"
rm "$3/dumpsys.txt"   # só interessa quando a extração falha
echo "$result"
