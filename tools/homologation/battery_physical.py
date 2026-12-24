#!/usr/bin/env python3
"""Homologação física do Battery Intelligence por ADB: leitura conferida com o sistema e custo do pilar.

Uso: python3 tools/homologation/battery_physical.py [--serial S]
     --rehearsal aceita emulador, para ensaiar o procedimento; o resultado nunca serve de evidência física.

Em aparelho físico o roteiro só lê: não simula bateria, não muda economia nem configuração. A simulação pelo `dumpsys battery`
roda apenas em emulador e é desfeita no fim. Não grava no registro.
"""
import argparse
import json
import re
import shutil
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from neural_physical import CATALOG, identify  # noqa: E402
from physical import ROOT, VIRTUAL, Device, choose, digest, git, step  # noqa: E402

REPORTS = ROOT / "reports/battery/physical"
PACKAGE = "com.elonext.poco.battery.android.test"
RUNNER = f"{PACKAGE}/androidx.test.runner.AndroidJUnitRunner"
TESTS = ",".join(f"com.elonext.poco.battery.android.{t}" for t in ("BatteryDeviceTest", "BatteryHomologationTest"))
COUNT = 7
APK = "battery/build/outputs/apk/androidTest/debug/battery-debug-androidTest.apk"
SOURCES = ("tools/homologation", "core", "engine", "neural-core", "thermal-core", "battery-core", "battery", "catalog", "gradle", "build.gradle.kts", "settings.gradle.kts", "gradle.properties")
CRITERIA = ("BI-02.4", "BI-06.4", "BI-07.4", "BI-08.4", "BI-09.4", "BI-13.4", "BI-15.4", "BI-24.4")


def joined(log, kind):
    """Remonta o JSON que o teste escreveu em pedaços no logcat."""
    parts = re.findall(rf"PocoBattery\s*:\s+{kind} (\d+) (.*)", log)
    return json.loads("".join(text for _, text in sorted(parts, key=lambda p: int(p[0])))) if parts else None


def system_level(dump):
    """Carga e fonte segundo `dumpsys battery`, leitura independente do aplicativo."""
    level, scale = (re.search(rf"^\s*{k}: (\d+)", dump, re.M) for k in ("level", "scale"))
    if not level or not scale or not int(scale.group(1)):
        return None
    powered = [m.group(1) for m in re.finditer(r"^\s*(AC|USB|Wireless|Dock) powered: true", dump, re.M)]
    return {"percent": int(level.group(1)) * 100 // int(scale.group(1)), "plugged": bool(powered)}


def conclusions(run):
    """PASS só com o que foi observado; sem o fato, NAO_MEDIDO. Quem verifica confere antes de registrar."""
    if run["rehearsal"]:
        return {k: "NAO_MEDIDO: ensaio em emulador" for k in CRITERIA}
    result = {k: "NAO_MEDIDO: exige o procedimento manual de docs/battery/TESTS.md" for k in CRITERIA}
    sample, system = run["diagnostics"]["sample"] or {}, run["system"]
    same = system and sample.get("percent") is not None and abs(sample["percent"] - system["percent"]) <= 1 and (sample.get("plug") != "NONE") == system["plugged"]
    result["BI-02.4"] = "PASS" if same and run["exit"] == 0 else "FAIL"
    return result


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serial")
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
    if not a.apk and not step("compilar o pacote de teste", ["./gradlew", ":battery:assembleDebugAndroidTest", "--console=plain"], out / "build.log"):
        return 1
    apk = out / "test.apk"
    shutil.copyfile(a.apk or ROOT / APK, apk)
    package_sha = digest(apk)
    subprocess.run([*adb.base, "install", "-r", "-t", str(apk)], check=True, capture_output=True)
    apk.unlink()
    adb.shell("logcat -c", check=False)
    system = system_level(adb.shell("dumpsys battery", check=False))
    output = adb.shell(f"am instrument -w -e class {TESTS} {RUNNER}", check=False)
    log = adb.shell("logcat -d -s PocoBattery:I", check=False)
    subprocess.run([*adb.base, "uninstall", PACKAGE], capture_output=True)
    passed = re.search(rf"^OK \({COUNT} tests\)", output, re.M) is not None
    if not emulator and (git("rev-parse", "HEAD") != commit or git("status", "--porcelain", "--", *SOURCES)):
        raise SystemExit("Medição descartada: o código mudou durante a medição")
    run = {"commit": commit, "apkSha256": package_sha, "sdk": int(adb.prop("ro.build.version.sdk")), "rehearsal": emulator, "system": system,
           "device": identify(adb.prop("ro.product.model"), adb.prop("ro.product.device"), json.loads(CATALOG.read_text("utf-8"))),
           "skin": adb.prop("ro.mi.os.version.name") or adb.prop("ro.miui.ui.version.name"), "exit": 0 if passed else 1,
           "cost": joined(log, "COST"), "events": joined(log, "EVENT"), "diagnostics": joined(log, "DIAG")}
    if not passed or not run["cost"] or not run["diagnostics"]:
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
