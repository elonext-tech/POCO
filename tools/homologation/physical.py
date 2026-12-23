#!/usr/bin/env python3
"""Homologação física por ADB: executa tudo no aparelho e grava em reports/physical/<codinome>/.

Uso: python3 tools/homologation/physical.py [--serial S] [--starts 20] [--monitor-minutes 10]
     --rehearsal aceita emulador, para ensaiar o procedimento; o resultado nunca serve de evidência física.

Mede e resume. Não grava no registro: quem verifica confere o resumo e roda os comandos que ele imprime.
"""
import argparse
import hashlib
import json
import math
import os
import re
import statistics
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = "com.elonext.poco.diagnostic"
EVIDENCE = f"/sdcard/Android/data/{PACKAGE}/files/poco-homologation.json"
SDK_ADB = Path(os.environ.get("ANDROID_HOME", "/opt/android-sdk")) / "platform-tools/adb"
ADB = str(SDK_ADB) if SDK_ADB.exists() else "adb"
TEST_APK = "engine/build/outputs/apk/androidTest/debug/engine-debug-androidTest.apk"
APK = "sample/build/outputs/apk/minified/sample-minified.apk"
BASIC_LIMIT_MS = 1_000
CACHE_LIMIT_MS = 50
MINIMUM_MONITOR_S = 300
VIRTUAL = ("ranchu", "goldfish", "cutf", "vbox", "generic")
TARGET = "klee"  # POCO X8 Pro no catálogo


def p95(values):
    ordered = sorted(values)
    return ordered[math.ceil(0.95 * len(ordered)) - 1]


def series(values):
    return {"runs": values, "median": statistics.median(values), "p95": p95(values), "max": max(values)}


def cpu_seconds(stat, ticks):
    """utime + stime de /proc/<pid>/stat; o nome do processo pode ter espaços e parênteses."""
    fields = stat.rsplit(")", 1)[1].split()
    return (int(fields[11]) + int(fields[12])) / ticks


def app_uid(dump):
    """UID em `dumpsys package`: `userId=` até o Android 13 e `appId=` nos atuais."""
    found = re.search(r"\b(?:userId|appId)=(\d+)", dump)
    return int(found.group(1)) if found else None


def power_mah(stats, uid):
    found = re.search(rf"^\s*uid u0a{uid - 10_000}: ([\d.]+(?:E-?\d+)?)", stats, re.M | re.I) if uid else None
    return float(found.group(1)) if found else None


def across(diagnosis):
    """Validação e GPU de todas as execuções: uma única falha entre elas conta."""
    return {"validationFailures": sum(v["FAIL"] for v in diagnosis["validation"]), "gpu": diagnosis["gpu"]}


def conclusions(run):
    """Situação de cada critério físico. PASS só com aparelho físico, POCO identificado com certeza e limite cumprido."""
    context, device = run["context"], run["device"]
    physical = not run["rehearsal"] and context["environment"] == "PHYSICAL_DEVICE" and context.get("isPoco") is True
    exact = device["match"] == "EXACT" and not device["romSignals"] and device["codename"] == device["catalogId"]
    healthy = run["instrumented"] and run["diagnosis"] and run["validationFailures"] == 0
    gpu = run["gpu"]["openGlEs"] == "OPERATION_VERIFIED" and run["gpu"]["vulkan"] == "OPERATION_VERIFIED"
    watched = run["monitor"]
    measured = bool(watched) and watched["valid"] and watched["seconds"] >= MINIMUM_MONITOR_S and watched["estimatedMah"] is not None

    def verdict(ok, applicable=True):
        return "NOT_PHYSICAL" if not physical else "NOT_APPLICABLE" if not applicable else "PASS" if ok else "FAIL"
    out = {
        "PE-010.1": verdict(healthy and gpu and not device["romSignals"], run["oem"]["kind"] == "HYPEROS"),
        "PE-015.2": verdict(run["diagnosis"]),
        "PG-001": verdict(not run["degraded"] and run["basicMs"]["max"] <= BASIC_LIMIT_MS),
        "PG-002": verdict(not run["degraded"] and run["cacheMs"]["p95"] <= CACHE_LIMIT_MS),
        # O critério não fixa um número: a medição existe, a decisão é de quem verifica.
        "PE-020.2": "NOT_PHYSICAL" if not physical else "MEASURED" if measured else "FAIL",
    }
    rest = all(out[c] == "PASS" for c in ("PE-010.1", "PE-015.2", "PG-001", "PG-002")) and measured
    out["PG-009"] = verdict(rest and exact, device["catalogId"] == TARGET)
    return out


class Device:
    def __init__(self, serial):
        self.base = [ADB, "-s", serial]

    def shell(self, command, check=True):
        done = subprocess.run([*self.base, "shell", command], capture_output=True, text=True, timeout=120)
        if check and done.returncode:
            raise SystemExit(f"Falha no aparelho: {command}\n{done.stdout}{done.stderr}")
        return done.stdout.replace("\r", "").strip()

    def prop(self, name):
        return self.shell(f"getprop {name}")

    def start(self, fresh):
        """Um processo novo com a inicialização básica; devolve o JSON que o próprio aplicativo mediu."""
        self.shell(f"am force-stop {PACKAGE}")
        if fresh:
            self.shell(f"pm clear {PACKAGE}")
        self.shell(f"rm -f {EVIDENCE}; test ! -e {EVIDENCE}")
        self.shell(f"am start -W -n {PACKAGE}/com.elonext.poco.sample.DiagnosticActivity")
        for _ in range(120):
            text = self.shell(f"cat {EVIDENCE} 2>/dev/null", check=False)
            if text:
                try:
                    return json.loads(text)
                except ValueError:
                    pass  # gravação em andamento
            time.sleep(0.5)
        raise SystemExit("O aplicativo não gravou o resultado. Confira a tela do aparelho e o logcat.")


def starts(device, count, fresh):
    """Tempos de `count` processos novos. Resultado repetido ou de outra origem invalida a medição inteira."""
    values, seen, degraded = [], set(), []
    for _ in range(count):
        data = device.start(fresh)
        snapshot, expected = data["snapshot"], "FRESH" if fresh else "CACHE"
        if snapshot["origin"] != expected:
            raise SystemExit(f"Origem {snapshot['origin']}, esperada {expected}: a medição não vale")
        # O tempo exato e o estado lido mudam a cada processo; tudo igual é o mesmo arquivo lido de novo.
        mark = (data["elapsedMs"], json.dumps(snapshot["timingsMs"], sort_keys=True))
        if mark in seen:
            raise SystemExit("O mesmo resultado foi lido duas vezes: a medição não vale")
        seen.add(mark)
        degraded += [d["component"] for d in snapshot["degradations"]]
        values.append(round(data["elapsedMs"], 2))
    return values, degraded


def watch(device, pid, seconds, foreground):
    """CPU usada por `pid`. Devolve None se a tela apagar, o processo mudar ou o aplicativo sair da frente."""
    ticks = int(device.shell("getconf CLK_TCK", check=False) or 100)
    read = f"cat /proc/{pid}/stat"
    before, begin = cpu_seconds(device.shell(read), ticks), time.monotonic()
    while (left := seconds - (time.monotonic() - begin)) > 0:
        time.sleep(min(10, left))
        if device.shell(f"pidof {PACKAGE}", check=False) != pid:
            return None
        if foreground:
            awake = "mWakefulness=Awake" in device.shell("dumpsys power", check=False)
            top = re.search(r"ResumedActivity[:=].*", device.shell("dumpsys activity activities", check=False))
            if not awake or not top or PACKAGE not in top.group(0):
                return None
    elapsed = time.monotonic() - begin
    used = cpu_seconds(device.shell(read), ticks) - before
    return {"seconds": round(elapsed), "cpuSeconds": round(used, 2), "cpuPercentOfOneCore": round(100 * used / elapsed, 3)}


def monitor(device, seconds):
    """Aplicativo aberto com o monitor ligado e, como linha de base, o mesmo processo em segundo plano, onde o monitor para."""
    timeout = device.shell("settings get system screen_off_timeout")
    try:
        device.shell(f"settings put system screen_off_timeout {int(seconds * 1000) + 600_000}", check=False)
        device.start(fresh=False)
        pid = device.shell(f"pidof {PACKAGE}")
        uid = app_uid(device.shell(f"dumpsys package {PACKAGE}"))
        time.sleep(10)  # o desenho da tela não faz parte do monitor
        device.shell("dumpsys battery unplug; dumpsys batterystats --reset", check=False)
        active = watch(device, pid, seconds, foreground=True)
        stats = device.shell(f"dumpsys batterystats {PACKAGE}", check=False)
        device.shell("input keyevent KEYCODE_HOME")
        time.sleep(5)
        idle = watch(device, pid, max(20, seconds / 5), foreground=False)
    finally:
        device.shell("dumpsys battery reset", check=False)
        restore = f"put system screen_off_timeout {timeout}" if timeout.isdigit() else "delete system screen_off_timeout"
        device.shell(f"settings {restore}", check=False)
    return {"valid": active is not None, **(active or {"seconds": 0}), "estimatedMah": power_mah(stats, uid), "background": idle,
            "note": "Tela acesa e aplicativo em primeiro plano conferidos a cada 10 s; cabo USB ligado; mAh é estimativa do próprio Android e inclui o desenho da tela."}


def choose(serial):
    rows = subprocess.run([ADB, "devices"], capture_output=True, text=True, check=True).stdout.splitlines()[1:]
    states = dict(r.split("\t")[:2] for r in rows if "\t" in r)
    ready = [s for s, state in states.items() if state == "device"]
    if serial in ready or (serial is None and len(ready) == 1):
        return serial or ready[0]
    if "unauthorized" in states.values():
        raise SystemExit("Aceite a depuração USB na tela do aparelho e rode de novo.")
    raise SystemExit("Nenhum aparelho pronto." if not ready else "Há mais de um aparelho: escolha com --serial.")


def git(*args):
    return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, check=True).stdout.strip()


def digest(path):
    return hashlib.sha256((ROOT / path).read_bytes()).hexdigest()


def step(name, command, log, secret=None):
    print(f"-> {name}", flush=True)
    with open(log, "w", encoding="utf-8") as f:
        code = subprocess.run(command, cwd=ROOT, stdout=f, stderr=subprocess.STDOUT).returncode
    if secret:  # o adb cita o número de série nas mensagens de erro
        log.write_text(log.read_text("utf-8", "replace").replace(secret, "<aparelho>"), "utf-8")
    print(f"   {'ok' if code == 0 else 'FALHOU, ver ' + str(log)}", flush=True)
    return code == 0


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serial")
    p.add_argument("--starts", type=int, default=20, help="aberturas novas e em cache (mínimo 5; padrão 20)")
    p.add_argument("--monitor-minutes", type=float, default=10)
    p.add_argument("--rehearsal", action="store_true", help="aceita emulador; nunca gera evidência física")
    p.add_argument("--skip-build", action="store_true", help="usa os APKs já compilados")
    p.add_argument("--out", help="pasta de saída (padrão: reports/physical/<codinome>)")
    a = p.parse_args()
    if a.starts < 5:
        p.error("--starts precisa ser pelo menos 5")
    if a.monitor_minutes * 60 < MINIMUM_MONITOR_S and not a.rehearsal:
        p.error(f"--monitor-minutes precisa ser pelo menos {MINIMUM_MONITOR_S // 60}")
    device = Device(choose(a.serial))
    serial = device.base[2]
    emulator = (device.prop("ro.kernel.qemu") == "1" or device.prop("ro.boot.qemu") == "1" or serial.startswith("emulator-")
                or any(v in device.prop("ro.hardware").lower() for v in VIRTUAL) or not device.prop("ro.product.cpu.abi").startswith("arm"))
    if emulator and not a.rehearsal:
        raise SystemExit("Isto é um emulador. A homologação exige aparelho físico; use --rehearsal só para ensaiar.")
    if not emulator:
        if a.skip_build:
            raise SystemExit("--skip-build só vale em ensaio: a evidência precisa vir da compilação do commit atual.")
        if git("status", "--porcelain", "--", "core", "engine", "sample", "catalog", "gradle", "build.gradle.kts", "settings.gradle.kts", "gradle.properties"):
            raise SystemExit("Há mudança não gravada no código. Grave ou descarte antes de homologar.")
    codename = re.sub(r"[^a-z0-9_-]", "", device.prop("ro.product.device").lower()) or "aparelho"
    out = Path(a.out).resolve() if a.out else ROOT / "reports/physical" / (f"ensaio-{codename}" if emulator else codename)
    out.mkdir(parents=True, exist_ok=True)

    if not a.skip_build:
        flag = ["-Ppoco.emulator=true"] if emulator else []
        if not step("compilar os APKs de teste", ["./gradlew", *flag, ":engine:assembleDebugAndroidTest", ":sample:assembleMinified", "--console=plain"], out / "build.log"):
            raise SystemExit(1)
    instrumented = step("testes instrumentados", ["bash", "scripts/instrument.sh", serial, str(out / "instrumented.txt")], out / "instrument.log", serial)
    diagnosis = step("diagnóstico completo, 5 processos", ["bash", "scripts/repeat_sample.sh", serial, APK, str(out / "diagnosis.json"), "5"], out / "diagnosis.log", serial)
    if not diagnosis:
        raise SystemExit("Sem o diagnóstico completo não há o que resumir. No HyperOS, ligue também \"Instalar via USB\".")
    full = json.loads(device.shell(f"cat {EVIDENCE}"))
    (out / "full.json").write_text(json.dumps(full, ensure_ascii=False, indent=1) + "\n", "utf-8")
    if "Success" not in device.shell(f"pm clear {PACKAGE}", check=False):
        raise SystemExit("O sistema recusou `pm clear`. No HyperOS, ligue \"Depuração USB (configurações de segurança)\" e rode de novo.")
    print(f"-> {a.starts} aberturas novas e {a.starts} em cache", flush=True)
    (fresh, bad), (cached, worse) = starts(device, a.starts, True), starts(device, a.starts, False)
    print(f"-> monitor por {a.monitor_minutes:g} min", flush=True)
    watched = monitor(device, a.monitor_minutes * 60)

    snapshot = full["snapshot"]
    run = {
        "environment": "EMULATOR" if emulator else full["context"]["environment"], "context": full["context"], "rehearsal": bool(emulator),
        "device": {"catalogId": snapshot["device"].get("catalogId"), "match": snapshot["device"]["match"],
                   "romSignals": snapshot["device"]["romSignals"], "codename": device.prop("ro.product.device")},
        "oem": snapshot["oem"], "apiLevel": snapshot["android"]["apiLevel"],
        "abis": device.prop("ro.product.cpu.abilist"), "pageSize": int(device.shell("getconf PAGE_SIZE", check=False) or 0) or None,
        "commit": git("rev-parse", "HEAD"), "apkSha256": {"engineTest": digest(TEST_APK), "sample": digest(APK)},
        "degraded": sorted({*bad, *worse}), "instrumented": instrumented, "diagnosis": diagnosis,
        **across(json.loads((out / "diagnosis.json").read_text("utf-8"))),
        "neural": snapshot["hardware"]["neural"], "basicMs": series(fresh), "cacheMs": series(cached), "monitor": watched,
    }
    run["criteria"] = conclusions(run)
    (out / "summary.json").write_text(json.dumps(run, ensure_ascii=False, indent=1) + "\n", "utf-8")
    subprocess.run([*device.base, "uninstall", PACKAGE], capture_output=True)

    print(f"\n{run['context']['deviceModel']} | {run['environment']} | GPU {run['gpu']} | páginas de {run['pageSize']} B")
    print(f"perfil básico: máximo {run['basicMs']['max']} ms | cache: P95 {run['cacheMs']['p95']} ms | monitor: {watched}")
    for criterion, result in run["criteria"].items():
        print(f"  {criterion}: {result}")
    if emulator:
        print("Ensaio em emulador: nada disto é evidência física.")
        return 0
    # A medição de bateria nunca é aprovada pelo script.
    label = f"{run['context']['deviceModel']} / {run['context']['systemBuild']}"
    try:
        shown = (out / "summary.json").relative_to(ROOT)
    except ValueError:
        shown = out / "summary.json"
    print("\nPara registrar o que passou, depois de conferir o resumo (o verificador não pode ser quem implementou):")
    for criterion, result in run["criteria"].items():
        if result == "PASS":
            print(f'python3 -m orchestration req-set {criterion} --agent <verificador> --state VERIFIED --evidence physical:{shown} --device "{label}"')
    return 0 if "FAIL" not in run["criteria"].values() else 1


if __name__ == "__main__":
    sys.exit(main())
