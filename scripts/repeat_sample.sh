#!/usr/bin/env bash
# Repete o diagnóstico completo em processo novo e registra a variação entre execuções.
# Uso: scripts/repeat_sample.sh <serial> <sample.apk> <saida.json> [repetições]
set -euo pipefail
cd "$(dirname "$0")/.."
adb=("${ANDROID_HOME:-/opt/android-sdk}/platform-tools/adb" -s "$1")
package=com.elonext.poco.diagnostic
work=$(mktemp -d)
"${adb[@]}" uninstall "$package" > /dev/null 2>&1 || true
"${adb[@]}" install -r "$2" > /dev/null
for n in $(seq "${4:-3}"); do
  "${adb[@]}" shell am force-stop "$package"
  "${adb[@]}" logcat -c
  "${adb[@]}" shell am start -W -n "$package/com.elonext.poco.sample.Homologation" > /dev/null
  for _ in $(seq 60); do
    "${adb[@]}" logcat -d -s PocoDiagnostic | grep -q "DONE full=true" && break
    "${adb[@]}" logcat -d -s AndroidRuntime:E | grep "Process: $package" && exit 1
    sleep 1
  done
  "${adb[@]}" logcat -d -s PocoDiagnostic | sed -n 's/.*\(DONE.*\)/\1/p'
  "${adb[@]}" exec-out cat "/sdcard/Android/data/$package/files/poco-homologation.json" > "$work/$n.json"
done
python3 - "$3" "$(git rev-parse --short HEAD)$(git diff --quiet HEAD -- core engine sample catalog || echo -dirty) $(sha256sum < "$2" | cut -c1-64)" "$work"/*.json <<'P'
import json, statistics as st, sys
out, origin, *files = sys.argv[1:]
commit, apk = origin.split()
runs = [json.load(open(f)) for f in files]
context = runs[0]["context"]
assert all(r["context"]["environment"] == context["environment"] for r in runs)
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
    "gpu": {k: runs[0]["snapshot"]["hardware"]["gpu"][k]["stage"] for k in ("openGlEs", "vulkan")},
    "validation": [{r2: sum(c["result"] == r2 for c in r["validation"]["components"]) for r2 in ("PASS", "NOT_EVALUATED", "FAIL")} for r in runs],
}
json.dump(result, open(out, "w"), ensure_ascii=False, indent=1)
print(out, result["environment"], "diagnóstico", result["diagnosisMs"]["runs"], "ms")
P
