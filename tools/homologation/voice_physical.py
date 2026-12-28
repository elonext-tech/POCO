#!/usr/bin/env python3
"""Homologação física do Voice Engine por ADB: capacidades de áudio e captura real.

Uso: python3 tools/homologation/voice_physical.py [--serial S]
     --rehearsal aceita emulador, para ensaiar o procedimento; o resultado nunca serve de evidência física.

Em aparelho físico o roteiro instala o pacote de teste já com a permissão do microfone, mede e o remove, e limpa o log do sistema para
guardar só o desta medição. O som captado não é gravado: saem só contagens, níveis e tempos. Não grava no registro.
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

REPORTS = ROOT / "reports/voice/physical"
PACKAGE = "com.elonext.poco.voice.android.test"
RUNNER = f"{PACKAGE}/androidx.test.runner.AndroidJUnitRunner"
TESTS = ",".join(f"com.elonext.poco.voice.android.{t}" for t in ("capture.MicrophoneDeviceTest", "VoiceHomologationTest"))
COUNT = 6
APK = "voice/build/outputs/apk/androidTest/debug/voice-debug-androidTest.apk"
SOURCES = ("tools/homologation", "core", "engine", "neural-core", "instant-core", "thermal-core", "memory-core", "battery-core", "voice-core", "voice-onnx", "voice", "catalog", "gradle", "build.gradle.kts", "settings.gradle.kts", "gradle.properties")
CRITERIA = ("VE-02.4", "VE-03.4", "VE-04.4", "VE-06.4", "VE-22.4", "VE-23.4", "VE-24.4")


def joined(log, kind):
    """Remonta o JSON que o teste escreveu em pedaços no logcat."""
    parts = re.findall(rf"PocoVoice\s*:\s+{kind} (\d+) (.*)", log)
    return json.loads("".join(text for _, text in sorted(parts, key=lambda p: int(p[0])))) if parts else None


def input_types(dump):
    """Microfones ligados segundo o `dumpsys audio`, independente do aplicativo. None = saída que o roteiro não reconhece."""
    found = set(re.findall(r"AUDIO_DEVICE_IN_([A-Z_]+)|type:0x[0-9a-f]+ \((\w*mic\w*|bt_sco_hs|usb_headset|usb_device|headset)\)", dump))
    return sorted({(a or b).lower() for a, b in found}) or None


def captured(run):
    """Captura contínua: quadros chegaram, nenhum se perdeu, o som não é zero e o microfone voltou a abrir em todos os ciclos."""
    c = run.get("capture") or {}
    return (c.get("seconds", 0) >= 60 and c.get("frames", 0) >= c["seconds"] * 1000 / 32 * 0.98 and c.get("lostSamples") == 0
            and c.get("silent") is False and c.get("cycles", 0) >= 20 and c.get("reopened") == c.get("cycles"))


def conclusions(run):
    """PASS só com o que foi observado; sem o fato, NAO_MEDIDO. Quem verifica confere antes de registrar."""
    if run["rehearsal"]:
        return {k: "NAO_MEDIDO: ensaio em emulador" for k in CRITERIA}
    result = {k: "NAO_MEDIDO: exige o procedimento manual de docs/voice/TESTS.md" for k in CRITERIA}
    if not run.get("device"):
        return {k: "NAO_MEDIDO: aparelho fora do catálogo POCO" for k in CRITERIA}
    result["VE-02.4"] = "PASS" if run["exit"] == 0 and run["capabilities"].get("inputs") and run["system"] else "FAIL"
    result["VE-03.4"] = "PASS" if run["exit"] == 0 and captured(run) else "FAIL"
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
    # Antes de compilar e medir: depois disso, um cabo solto faria o adb responder com o número de série.
    phone = {"sdk": int(adb.prop("ro.build.version.sdk")),
             "device": identify(adb.prop("ro.product.model"), adb.prop("ro.product.device"), json.loads(CATALOG.read_text("utf-8"))),
             "skin": adb.prop("ro.mi.os.version.name") or adb.prop("ro.miui.ui.version.name")}
    # Um resultado antigo não pode sobrar de uma rodada que falhe.
    (out / "summary.json").unlink(missing_ok=True)
    if not a.apk and not step("compilar o pacote de teste", ["./gradlew", ":voice:assembleDebugAndroidTest", "--console=plain"], out / "build.log"):
        return 1
    apk = out / "test.apk"
    shutil.copyfile(a.apk or ROOT / APK, apk)
    package_sha = digest(apk)
    try:
        # Sem check=True: o erro do Python mostraria o comando, que traz o número de série.
        if subprocess.run([*adb.base, "install", "-r", "-t", "-g", str(apk)], capture_output=True).returncode != 0:
            raise SystemExit("O aparelho recusou a instalação do pacote de teste. No HyperOS, ligue \"Instalar via USB\".")
        adb.shell("logcat -c", check=False)
        system = input_types(adb.shell("dumpsys audio", check=False))
        output = adb.shell(f"am instrument -w -e seconds {5 if emulator else 60} -e class {TESTS} {RUNNER}", check=False)
        log = adb.shell("logcat -d -s PocoVoice:I", check=False)
    except subprocess.TimeoutExpired:
        raise SystemExit("O aparelho demorou demais para responder. Nada foi concluído.") from None
    finally:
        apk.unlink(missing_ok=True)
        subprocess.run([*adb.base, "uninstall", PACKAGE], capture_output=True)
    passed = re.search(rf"^OK \({COUNT} tests\)", output, re.M) is not None
    if not emulator and (git("rev-parse", "HEAD") != commit or git("status", "--porcelain", "--", *SOURCES)):
        raise SystemExit("Medição descartada: o código mudou durante a medição")
    run = {"commit": commit, "apkSha256": package_sha, **phone, "rehearsal": emulator, "system": system,
           "exit": 0 if passed else 1,
           "capabilities": joined(log, "CAPS"), "capture": joined(log, "CAPTURE")}
    if not passed or not run["capabilities"] or not run["capture"]:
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
