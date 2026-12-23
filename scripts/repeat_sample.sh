#!/usr/bin/env bash
# Repete o diagnóstico completo em processo novo e registra a variação entre execuções.
# Uso: scripts/repeat_sample.sh <serial> <sample.apk> <saida.json> [repetições]
set -euo pipefail
cd "$(dirname "$0")/.."
adb=("${ANDROID_HOME:-/opt/android-sdk}/platform-tools/adb" -s "$1")
package=com.elonext.poco.diagnostic
evidence=/sdcard/Android/data/$package/files/poco-homologation.json
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
"${adb[@]}" uninstall "$package" > /dev/null 2>&1 || true
"${adb[@]}" install -r "$2" > /dev/null
# Sem isto a mesma função sai ora interpretada, ora compilada, com diferença de até 25 vezes entre execuções.
"${adb[@]}" shell cmd package compile -m speed -f "$package" | grep -q Success || { echo "o Android não compilou o aplicativo"; exit 1; }
for n in $(seq "${4:-3}"); do
  "${adb[@]}" shell am force-stop "$package"
  # Sem o arquivo e o registro do processo anterior, uma execução nunca é contada duas vezes.
  "${adb[@]}" shell rm -f "$evidence" || {
    echo "o Android não deixa o adb acessar os arquivos do aplicativo (limite do Android 11). Em emulador, rode 'adb root' antes."; exit 1; }
  "${adb[@]}" shell am start -W -n "$package/com.elonext.poco.sample.Homologation" > /dev/null
  pid=$("${adb[@]}" shell pidof "$package" | tr -d '\r' || true)
  [[ -n $pid ]] || { echo "o aplicativo encerrou ao abrir (execução $n)"; exit 1; }
  result=
  for _ in $(seq 60); do
    result=$("${adb[@]}" logcat -d --pid="$pid" -s PocoDiagnostic | tr -d '\r' | sed -n 's/.*\(DONE full=true.*\)/\1/p')
    [[ -n $result ]] && break
    [[ $("${adb[@]}" shell pidof "$package" | tr -d "\r") == "$pid" ]] || { echo "o aplicativo caiu na execução $n"; exit 1; }
    sleep 1
  done
  [[ -n $result ]] || { echo "sem resultado em 60 s na execução $n"; exit 1; }
  echo "$result"
  "${adb[@]}" exec-out cat "$evidence" > "$work/$n.json"
done
# As medições seguintes, como a abertura do perfil, valem para o aplicativo como o usuário o instala.
"${adb[@]}" shell cmd package compile --reset "$package" > /dev/null || true
python3 - "$3" "$(git log -1 --format=%h -- core engine sample catalog)$(git diff --quiet HEAD -- core engine sample catalog || echo -dirty) $(sha256sum < "$2" | cut -c1-64)" "$work"/*.json <<'P'
import json, statistics as st, sys
out, origin, *files = sys.argv[1:]
commit, apk = origin.split()
runs = [json.load(open(f)) for f in files]
context = runs[0]["context"]
assert len({r["snapshot"]["createdAtMs"] for r in runs}) == len(runs), "execução repetida: o mesmo resultado foi lido duas vezes"
assert all(r["context"]["environment"] == context["environment"] for r in runs)
# Fixado antes de medir. Abaixo de 10 us a leitura do relógio domina o tempo e a variação só é informada.
LIMIT_PERCENT, FLOOR_NS = 30, 10_000
def spread(values):
    middle = st.median(values)
    return {"runs": values, "median": middle, "min": min(values), "max": max(values),
            "spreadPercent": round(100 * (max(values) - min(values)) / middle, 1) if middle else None}
names = [m["name"] for m in runs[0]["measurements"]]
def series(name, key):
    return spread([next(m[key] for m in r["measurements"] if m["name"] == name) for r in runs])
result = {
    "commit": commit, "apkSha256": apk, "context": context, "environment": context["environment"], "representsPocoPerformance": context["environment"] == "PHYSICAL_DEVICE" and context["isPoco"],
    "deviceModel": context["deviceModel"], "systemBuild": context["systemBuild"], "apiLevel": runs[0]["snapshot"]["android"]["apiLevel"],
    "repetitions": len(runs), "diagnosisMs": spread([round(r["elapsedMs"], 1) for r in runs]),
    "measurements": {n: {"medianNs": series(n, "medianNs"), "p95Ns": series(n, "p95Ns")} for n in names},
    # Execuções que discordam aparecem todas: um sucesso isolado não representa a série.
    "gpu": {k: " / ".join(dict.fromkeys(r["snapshot"]["hardware"]["gpu"][k]["stage"] for r in runs)) for k in ("openGlEs", "vulkan")},
    "validation": [{r2: sum(c["result"] == r2 for c in r["validation"]["components"]) for r2 in ("PASS", "NOT_EVALUATED", "FAIL")} for r in runs],
    "notEvaluated": sorted({c["component"] for r in runs for c in r["validation"]["components"] if c["result"] == "NOT_EVALUATED"}),
    "degradations": sorted({f'{d["component"]}: {d["error"]["code"]}' for r in runs for d in r["snapshot"]["degradations"]}),
}
unstable = sorted(n for n, m in result["measurements"].items() if m["medianNs"]["median"] >= FLOOR_NS and m["medianNs"]["spreadPercent"] > LIMIT_PERCENT)
result["repeatability"] = {"compilation": "speed", "limitPercent": LIMIT_PERCENT, "floorNs": FLOOR_NS, "unstable": unstable, "ok": not unstable}
json.dump(result, open(out, "w"), ensure_ascii=False, indent=1)
print(out, result["environment"], "diagnóstico", result["diagnosisMs"]["runs"], "ms | reproduzível:", "sim" if not unstable else f"não, {unstable}")
P
