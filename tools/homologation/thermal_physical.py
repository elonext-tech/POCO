#!/usr/bin/env python3
"""Homologação física do Thermal Control por ADB: carga sustentada com e sem calor, recuperação e conferência das leituras.

Uso: python3 tools/homologation/thermal_physical.py [--serial S] [--seconds 900] [--profile C|M|X|F]
     --rehearsal aceita emulador, para ensaiar o procedimento; o resultado nunca serve de evidência física.

Antes: bateria acima de 50%, aparelho fora da tomada (depuração por Wi-Fi), sem capa, em superfície ventilada e longe do sol.
O roteiro só gera carga de CPU pelo próprio teste. Não injeta temperatura em aparelho físico, não altera proteção do
fabricante e para sozinho quando o Android avisa calor severo. Não grava no registro.
"""
import argparse
import json
import re
import shutil
import subprocess
import sys
import threading
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from neural_physical import CATALOG, identify, powered  # noqa: E402
from physical import ROOT, VIRTUAL, Device, choose, digest, git, step  # noqa: E402

REPORTS = ROOT / "reports/thermal/physical"
PACKAGE = "com.elonext.poco.thermal.android.test"
RUNNER = f"{PACKAGE}/androidx.test.runner.AndroidJUnitRunner"
TEST = "com.elonext.poco.thermal.android.ThermalHomologationTest"
APK = "thermal/build/outputs/apk/androidTest/debug/thermal-debug-androidTest.apk"
SOURCES = ("tools/homologation", "core", "engine", "neural-core", "thermal-core", "thermal", "catalog", "gradle", "build.gradle.kts", "settings.gradle.kts", "gradle.properties")


def joined(log, kind):
    """Remonta o JSON que o teste escreveu em pedaços no logcat."""
    parts = re.findall(rf"PocoThermal\s*:\s+{kind} (\d+) (.*)", log)
    return json.loads("".join(text for _, text in sorted(parts, key=lambda p: int(p[0])))) if parts else None


def reading(adb):
    """Leitura independente do aplicativo: o que o sistema informa sobre a bateria e o estado térmico."""
    battery = adb.shell("dumpsys battery", check=False)
    thermal = adb.shell("dumpsys thermalservice", check=False)
    level = re.search(r"Thermal Status: (\d+)", thermal)
    celsius = re.search(r"temperature: (\d+)", battery)
    return {"atS": round(time.monotonic(), 1), "status": int(level.group(1)) if level else None, "batteryCelsius": int(celsius.group(1)) / 10 if celsius else None}


def conclusions(run):
    """PASS só com o que foi observado; sem o fato, NAO_MEDIDO. Quem verifica confere antes de registrar."""
    if run["rehearsal"]:
        return {k: "NAO_MEDIDO: ensaio em emulador" for k in ("TC-02.4", "TC-04.4", "TC-05.4", "TC-09.4", "TC-13.4", "TC-20.4", "TC-22.4", "TC-24.4")}
    report, diag, seen = run["benchmark"], run["diagnostics"], [r for r in run["system"] if r["status"] is not None]
    caps = diag["capabilities"]
    peak, sustained = max((r["status"] for r in seen), default=None), report["sustained"]
    system_c = [r["batteryCelsius"] for r in run["system"] if r["batteryCelsius"] is not None]
    app_c = sustained["batteryCelsiusAfter"]
    return {
        "TC-02.4": "PASS" if caps["status"] == "SUPPORTED" and run["exit"] == 0 else "FAIL",
        "TC-04.4": "NAO_MEDIDO: o aparelho não chegou à limitação" if not peak else "PASS" if (sustained["headroomPeak"] or 0) >= 0.85 else "FAIL",
        "TC-05.4": "NAO_MEDIDO: exige rodada durante carga" if not run["plugged"] else "PASS" if app_c and system_c and min(abs(app_c - c) for c in system_c) <= 1 else "FAIL",
        "TC-09.4": "NAO_MEDIDO: compare as mudanças de nível com o estado do sistema no resumo",
        "TC-13.4": "NAO_MEDIDO: medir com a sessão de dicas ligada e desligada",
        "TC-20.4": "NAO_MEDIDO: o aparelho não chegou à limitação" if not peak else "PASS" if report["recoveryMs"] is not None and len([e for e in diag["history"] if e["to"] in ("ELEVATED", "CRITICAL", "EMERGENCY")]) <= 1 else "FAIL",
        "TC-22.4": "PASS" if run["skin"] and run["exit"] == 0 else "NAO_MEDIDO: interface MIUI ou HyperOS não identificada",
        "TC-24.4": "PASS" if sustained["energyMwh"] and sustained["durationMs"] >= 600_000 else "NAO_MEDIDO: tomada ligada, medidor ausente ou carga menor que 10 min",
    }


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serial")
    p.add_argument("--seconds", type=int, default=900)
    p.add_argument("--profile", choices="CMXF", default="C")
    p.add_argument("--rehearsal", action="store_true", help="aceita emulador; nunca gera evidência física")
    p.add_argument("--apk", help="pacote de teste já compilado; só em ensaio")
    a = p.parse_args()
    adb = Device(choose(a.serial))
    emulator = (adb.prop("ro.kernel.qemu") == "1" or adb.prop("ro.boot.qemu") == "1" or adb.base[2].startswith("emulator-")
                or any(v in adb.prop("ro.hardware").lower() for v in VIRTUAL) or not adb.prop("ro.product.cpu.abi").startswith("arm"))
    if emulator and not a.rehearsal:
        raise SystemExit("Isto é um emulador. A homologação exige aparelho físico; use --rehearsal só para ensaiar.")
    if not emulator and (a.apk or git("status", "--porcelain", "--", *SOURCES)):
        raise SystemExit("A evidência física precisa vir da compilação do commit atual, sem mudança pendente e sem --apk.")
    commit = git("rev-parse", "HEAD")
    codename = re.sub(r"[^a-z0-9_-]", "", adb.prop("ro.product.device").lower()) or "aparelho"
    out = REPORTS / (f"ensaio-{codename}" if emulator else codename)
    out.mkdir(parents=True, exist_ok=True)
    if not a.apk and not step("compilar o pacote de teste", ["./gradlew", ":thermal:assembleDebugAndroidTest", "--console=plain"], out / "build.log"):
        return 1
    apk = out / "test.apk"
    shutil.copyfile(a.apk or ROOT / APK, apk)
    package_sha = digest(apk)
    subprocess.run([*adb.base, "install", "-r", "-t", str(apk)], check=True, capture_output=True)
    apk.unlink()
    adb.shell("logcat -c", check=False)
    plugged = powered(adb.shell("dumpsys battery", check=False))
    system, done = [reading(adb)], threading.Event()

    def watch():
        while not done.wait(10):
            system.append(reading(adb))
    watcher = threading.Thread(target=watch, daemon=True)
    watcher.start()
    try:
        output = adb.shell(f"am instrument -w -e class {TEST} -e sustainSeconds {a.seconds} -e profile {a.profile} {RUNNER}", check=False)
    finally:
        done.set()
        watcher.join()
    log = adb.shell("logcat -d -s PocoThermal:I", check=False)
    subprocess.run([*adb.base, "uninstall", PACKAGE], capture_output=True)
    passed = re.search(r"^OK \(1 test\)", output, re.M) is not None
    if not emulator and (git("rev-parse", "HEAD") != commit or git("status", "--porcelain", "--", *SOURCES)):
        raise SystemExit("Medição descartada: o código mudou durante a medição")
    run = {"commit": commit, "apkSha256": package_sha, "sdk": int(adb.prop("ro.build.version.sdk")), "rehearsal": emulator, "plugged": plugged,
           "device": identify(adb.prop("ro.product.model"), adb.prop("ro.product.device"), json.loads(CATALOG.read_text("utf-8"))),
           "skin": adb.prop("ro.mi.os.version.name") or adb.prop("ro.miui.ui.version.name"), "exit": 0 if passed else 1,
           "benchmark": joined(log, "BENCH"), "diagnostics": joined(log, "DIAG"), "system": system}
    if not passed or not run["benchmark"] or not run["diagnostics"]:
        print(output[-2000:])
        return 1
    run["criteria"] = conclusions(run)
    (out / "summary.json").write_text(json.dumps(run, ensure_ascii=False, indent=1) + "\n", "utf-8")
    for criterion, result in run["criteria"].items():
        print(f"  {criterion}: {result}")
    print("Ensaio em emulador: nada disto é evidência física." if emulator else f"Resumo: {(out / 'summary.json').relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
