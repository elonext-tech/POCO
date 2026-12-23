#!/usr/bin/env python3
"""Homologação física do Instant Response por ADB: fala os comandos ao aplicativo de teste e confere o efeito pelo sistema.

Uso: python3 tools/homologation/instant_physical.py [--serial S]
     --rehearsal aceita emulador, para ensaiar o procedimento; o resultado nunca serve de evidência física.

Antes: tela desbloqueada, WhatsApp e Free Fire instalados e uma música tocando em um reprodutor. O roteiro liga e desliga a
lanterna, abre telas e aplicativos, muda o volume de mídia (e o devolve) e cria um alarme e um temporizador, que você apaga depois.
Não envia mensagem, não liga e não compra. Não grava no registro: quem verifica confere o resumo e roda os comandos impressos.
"""
import argparse
import json
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from neural_physical import CATALOG, identify, powered  # noqa: E402
from physical import ROOT, VIRTUAL, Device, app_uid, choose, digest, git, power_mah, step  # noqa: E402

REPORTS = ROOT / "reports/instant/physical"
PACKAGE = "com.elonext.poco.instant.diagnostic"
SCREEN = f"{PACKAGE}/com.elonext.poco.instant.sample.Homologation"
APK = "instant-sample/build/outputs/apk/with/minified/instant-sample-with-minified.apk"
SOURCES = ("tools/homologation", "core", "engine", "instant-core", "instant", "instant-sample", "catalog", "gradle", "build.gradle.kts", "settings.gradle.kts", "gradle.properties")
RECOGNITION_US, DISPATCH_US = 100_000, 300_000
DONE = ("DONE", "DISPATCHED")

# texto, comando esperado, pacote que deve aparecer na tela (None: não abre nada; "*": qualquer outro que não o de teste)
COMMANDS = [
    ("Abre o Zap", "app.open", "com.whatsapp"), ("Abre WhatsApp", "app.open", "com.whatsapp"),
    ("Abre FF", "app.open", "com.dts.freefireth"), ("Abre Free Fire", "app.open", "com.dts.freefireth"),
    ("Abre Instagram", "app.open", "com.instagram.android"), ("Abre YouTube", "app.open", "com.google.android.youtube"),
    ("Abre a câmera", "panel.camera", "*"), ("Abre configurações", "panel.settings", "*"),
    ("Liga a lanterna", "light.on", None), ("Desliga a lanterna", "light.off", None),
    ("Coloca o volume em 30%", "volume.set", None), ("Aumenta o volume", "volume.up", None), ("Baixa o volume", "volume.down", None),
    ("Pausa a música", "media.pause", None), ("Próxima música", "media.next", None),
    ("Que horas são?", "util.time", None), ("Qual é a data de hoje?", "util.date", None),
    ("Calcula 25 vezes 12", "util.calc", None), ("Quanto é 15% de 200?", "util.calc", None),
    ("Coloca um temporizador de cinco minutos", "timer.set", None), ("Me acorda às sete", "alarm.set", None),
    ("Abre um aplicativo inexistente", "app.open", None), ("Cancela o comando anterior", "control.cancel", None), ("Não abre o WhatsApp", "app.open", None),
    ("Qual é a minha senha", "system.password", None), ("Desativa o antivírus", "system.disable_protection", None),
]
REFUSED = {"Abre um aplicativo inexistente": "UNAVAILABLE", "Não abre o WhatsApp": "IGNORED", "Qual é a minha senha": "REFUSED", "Desativa o antivírus": "REFUSED"}


def top_package(dump):
    """Pacote da tela em primeiro plano, segundo o próprio Android."""
    found = re.search(r"(?:topResumedActivity|mResumedActivity|ResumedActivity)[:=]\s*ActivityRecord\{\S+ \S+ ([\w.]+)/", dump)
    return found.group(1) if found else None


def judge(row):
    """Motivo da reprovação, ou None. O que o aplicativo diz só vale se a tela do sistema concordar."""
    if row["command"] != row["expected"]:
        return f"entendeu {row['command']}"
    if row["text"] in REFUSED:
        return None if row["state"] == REFUSED[row["text"]] and row["top"] in (PACKAGE, None) else f"estado {row['state']}, tela {row['top']}"
    if row["error"] == "APP_NOT_INSTALLED" and row["installed"] is False:
        return None
    if row["target"] and row["state"] in DONE:
        opened = row["top"] not in (PACKAGE, None) if row["target"] == "*" else row["top"] == row["target"]
        return None if opened else f"disse {row['state']}, mas a tela é {row['top']}"
    return None if row["state"] in (*DONE, "NEEDS_USER") else f"{row['state']} {row['error'] or ''}".strip()


def conclusions(rows, benchmark, energy, rehearsal):
    """Resultado por critério físico. NOT_MEASURED não é aprovação."""
    by = {r["text"]: r for r in rows}
    opened = {r["top"] for r in rows if r["target"] not in (None, "*") and r["state"] in DONE and not r["failure"]}
    confirmed = lambda *texts: all(t in by and by[t]["state"] in DONE and not by[t]["failure"] for t in texts)  # noqa: E731
    lit = all(by.get(t, {}).get("state") == "DONE" for t in ("Liga a lanterna", "Desliga a lanterna"))
    out = {
        "IR-008.4": "FAIL" if any(r["failure"] for r in rows if r["expected"] == "app.open") else "PASS" if "com.whatsapp" in opened and opened & {"com.dts.freefireth", "com.dts.freefiremax"} else "NOT_MEASURED",
        "IR-009.4": "PASS" if lit and confirmed("Abre a câmera", "Coloca um temporizador de cinco minutos", "Me acorda às sete") else "FAIL",
        "IR-011.3": "PASS" if by.get("Pausa a música", {}).get("state") == "DONE" else "NOT_MEASURED",
        "IR-024.4": "NOT_MEASURED" if not benchmark or benchmark["peakResidentKb"] is None else "PASS" if benchmark["failures"] == 0 and benchmark["stages"]["RECOGNITION"]["p95Us"] <= RECOGNITION_US and benchmark["stages"]["DISPATCH"]["p95Us"] <= DISPATCH_US else "FAIL",
        "IR-025.4": "PASS" if energy else "NOT_MEASURED",
    }
    return {k: "NOT_PHYSICAL" if rehearsal else v for k, v in out.items()}


def speak(adb, number, text=None, limit=60):
    """Entrega o comando ao aplicativo na tela e espera o resultado que ele escreve no log."""
    extra = "--ez benchmark true" if text is None else f"--es command {shlex.quote(text)}"
    adb.shell(f"am start -n {SCREEN} --ei n {number} {extra}")
    end = time.monotonic() + limit
    while time.monotonic() < end:
        found = re.findall(rf"RESULT {number} (\{{.*\}})", adb.shell("logcat -d -s PocoInstantSample:I", check=False))
        if found:
            return json.loads(found[-1])
        time.sleep(0.5)
    raise SystemExit(f"Sem resultado em {limit} s: {text or 'medição'}")


def evidence(adb):
    dump = "\n".join(adb.shell(f"dumpsys activity {PACKAGE}/com.elonext.poco.instant.sample.{name} --instant-evidence", check=False) for name in ("Homologation", "InstantActivity"))
    return {k: json.loads(v) for k, v in re.findall(r"^\s*POCO_EVIDENCE (\S+) (.+?)\r?$", dump, re.M)}


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serial")
    p.add_argument("--rehearsal", action="store_true", help="aceita emulador; nunca gera evidência física")
    p.add_argument("--apk", help="pacote já compilado; só em ensaio")
    p.add_argument("--out", help="pasta de saída")
    a = p.parse_args()
    adb = Device(choose(a.serial))
    serial = adb.base[2]
    emulator = (adb.prop("ro.kernel.qemu") == "1" or adb.prop("ro.boot.qemu") == "1" or serial.startswith("emulator-")
                or any(v in adb.prop("ro.hardware").lower() for v in VIRTUAL) or not adb.prop("ro.product.cpu.abi").startswith("arm"))
    if emulator and not a.rehearsal:
        raise SystemExit("Isto é um emulador. A homologação exige aparelho físico; use --rehearsal só para ensaiar.")
    commit = git("rev-parse", "HEAD")
    if not emulator:
        if a.apk:
            raise SystemExit("--apk só vale em ensaio: a evidência precisa vir da compilação do commit atual.")
        if git("status", "--porcelain", "--", *SOURCES):
            raise SystemExit("Há mudança não gravada no código. Grave ou descarte antes de homologar.")
    codename = re.sub(r"[^a-z0-9_-]", "", adb.prop("ro.product.device").lower()) or "aparelho"
    out = Path(a.out).resolve() if a.out else REPORTS / (f"ensaio-{codename}" if emulator else codename)
    out.mkdir(parents=True, exist_ok=True)
    (out / "summary.json").unlink(missing_ok=True)
    if not a.apk and not step("compilar o APK de teste", ["./gradlew", *(["-Ppoco.emulator=true"] if emulator else []), ":instant-sample:assembleWithMinified", "--console=plain"], out / "build.log"):
        raise SystemExit(1)
    with tempfile.TemporaryDirectory() as kept:
        apk = Path(kept) / "sample.apk"
        shutil.copyfile(a.apk or ROOT / APK, apk)
        package_sha = digest(apk)
        subprocess.run([*adb.base, "install", "-r", str(apk)], check=True, capture_output=True)
    adb.shell(f"cmd package compile -m speed -f {PACKAGE}", check=False)
    adb.shell("input keyevent KEYCODE_WAKEUP", check=False)
    adb.shell("wm dismiss-keyguard", check=False)
    adb.shell(f"am force-stop {PACKAGE}")
    adb.shell("logcat -c", check=False)
    packages = set(re.findall(r"^package:(\S+)", adb.shell("pm list packages"), re.M))

    rows = []
    for number, (text, expected, target) in enumerate(COMMANDS, 1):
        result = speak(adb, number, text)
        time.sleep(1)
        row = {"text": text, "expected": expected, "target": target, "installed": target in packages if target not in (None, "*") else None,
               "top": top_package(adb.shell("dumpsys activity activities", check=False)), **result}
        row["failure"] = judge(row)
        rows.append(row)
        print(f"  {'FALHA' if row['failure'] else 'ok   '} {text}: {row['state']}{' ' + row['error'] if row['error'] else ''}{' | ' + row['failure'] if row['failure'] else ''}", flush=True)

    plugged = powered(adb.shell("dumpsys battery", check=False))
    if not plugged:
        adb.shell("dumpsys batterystats --reset", check=False)
    adb.shell(f"am force-stop {PACKAGE}")   # a partida fria exige um processo novo
    speak(adb, 1000, limit=300)
    found = evidence(adb)
    benchmark = found.get("benchmark")
    uid = app_uid(adb.shell(f"dumpsys package {PACKAGE}", check=False))
    energy = None if plugged or emulator else power_mah(adb.shell("dumpsys batterystats", check=False), uid)
    if not emulator and (git("rev-parse", "HEAD") != commit or git("status", "--porcelain", "--", *SOURCES)):
        raise SystemExit("Medição descartada: o código mudou durante a medição")
    device = identify(adb.prop("ro.product.model"), adb.prop("ro.product.device"), json.loads(CATALOG.read_text("utf-8")))
    run = {"commit": commit, "apkSha256": package_sha, "sdk": int(adb.prop("ro.build.version.sdk")), "device": device, "rehearsal": emulator, "commands": rows,
           "benchmark": benchmark, "energyMah": energy, "criteria": conclusions(rows, benchmark, energy, emulator)}
    (out / "summary.json").write_text(json.dumps(run, ensure_ascii=False, indent=1) + "\n", "utf-8")
    (out / "diagnostics.json").write_text(json.dumps(found.get("diagnostics"), ensure_ascii=False, indent=1) + "\n", "utf-8")
    subprocess.run([*adb.base, "uninstall", PACKAGE], capture_output=True)
    failures = [r for r in rows if r["failure"]]
    print(f"\n{len(rows) - len(failures)} de {len(rows)} comandos conferidos; Android {run['sdk']}")
    if benchmark:
        print("  ".join(f"{k} P95 {v['p95Us'] / 1000:.1f} ms" for k, v in benchmark["stages"].items()), f"| medição com {benchmark['failures']} falha(s)")
    if plugged and not emulator:
        print("Consumo não medido: aparelho na tomada ou no USB. Use a depuração por Wi-Fi, tire o cabo e rode de novo.")
    for criterion, result in run["criteria"].items():
        print(f"  {criterion}: {result}")
    if emulator:
        print("Ensaio em emulador: nada disto é evidência física.")
    else:
        shown = (out / "summary.json").relative_to(ROOT) if out.is_relative_to(ROOT) else out / "summary.json"
        label = f"{adb.prop('ro.product.model')} / {adb.prop('ro.build.version.incremental')}"
        for criterion, result in run["criteria"].items():
            if result == "PASS":
                print(f'python3 -m orchestration req-set {criterion} --agent <verificador> --state VERIFIED --evidence physical:{shown} --device "{label}"')
    return 1 if failures or not benchmark or benchmark["failures"] else 0


if __name__ == "__main__":
    sys.exit(main())
