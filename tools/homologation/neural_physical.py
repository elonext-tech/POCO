#!/usr/bin/env python3
"""Homologação física do Neural Engine por ADB: mede no aparelho e grava em reports/neural/physical/<codinome>/.

Uso: python3 tools/homologation/neural_physical.py [--serial S] [--rounds 3] [--sustain-seconds 60] [--qnn VERSÃO]
     python3 tools/homologation/neural_physical.py --families     consolida NG-009 a partir dos aparelhos já medidos
     --rehearsal aceita emulador, para ensaiar o procedimento; o resultado nunca serve de evidência física.

--qnn inclui na variante Qualcomm o runtime QNN, de licença proprietária: só o proprietário decide aceitá-la.
O consumo só é medido fora da tomada, com o ADB por Wi-Fi. Não grava no registro: quem verifica confere o
resumo e roda os comandos que ele imprime.
"""
import argparse
import json
import re
import shutil
import statistics
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from physical import ROOT, VIRTUAL, Device, choose, digest, git, step  # noqa: E402

REPORTS = ROOT / "reports/neural/physical"
CATALOG = ROOT / "catalog/poco/poco-catalog.json"
PACKAGE = "com.elonext.poco.neural.diagnostic"
FAMILIES = ("C", "M", "X", "F")
OLD_LAUNCH_API = 29  # Android 10: os POCO de 2018 a 2020. O critério não fixa o corte; quem verifica decide.
MINIMUM_ROUNDS = 3
ACCELERATORS = {"NE-006.4": ("gpu", "litert-gpu", "GPU"), "NE-007.4": ("qualcomm", "litert-npu-qualcomm", "NPU_QUALCOMM"), "NE-008.3": ("mediatek", "litert-npu-mediatek", "NPU_MEDIATEK")}
GAIN = 1.05  # abaixo disso a diferença se confunde com a variação entre execuções
SOURCES = ("tools/homologation", "scripts", "core", "engine", "neural", "neural-core", "neural-sample", "models", "catalog", "gradle", "build.gradle.kts", "settings.gradle.kts", "gradle.properties")


def identify(model, codename, catalog):
    """Entrada do catálogo pelo código do modelo e, se ele servir a mais de um aparelho, pelo codinome; None na dúvida."""
    found = [d for d in catalog["devices"] if any(m["code"].upper() == model.upper() for m in d["models"])]
    if len(found) > 1:
        found = [d for d in found if d["codename"] == codename]
    if len(found) != 1:
        return None
    device = found[0]
    vendor = next((s.get("vendor") for s in catalog["socs"] if s["id"] == device["soc"]), None)
    return {"catalogId": device["id"], "name": device["name"], "family": device["family"], "launchApi": device["launchApi"], "socVendor": vendor}


def gains(rounds, slow, fast, valid, optional=False):
    """Razão entre os motores por modelo, sempre dentro da mesma rodada. `complete` é falso se o par faltou em alguma e
    `proven` se alguma não comprovou o motor rápido. Com `optional`, um modelo que nunca usa o motor rápido fica fora."""
    ratios = {}
    for rows in rounds:
        by = {(r["modelId"], r["engine"]): r for r in rows}
        for (model, engine), row in by.items():
            if engine == fast and (model, slow) in by:
                ratios.setdefault(model, []).append((round(by[model, slow]["medianNs"] / max(1, row["medianNs"]), 3), valid(row)))
    return {m: {"runs": [v for v, _ in r], "median": statistics.median(v for v, _ in r), "complete": len(r) == len(rounds), "proven": all(ok for _, ok in r)}
            for m, r in sorted(ratios.items()) if not optional or any(ok for _, ok in r)}


def native_kernel(row):
    return any(o.get("kernel", "").startswith("poco-native-") for o in row["placement"].get("operators") or [])


def optimized(row):
    return row["placement"].get("effective") == ["CPU_OPTIMIZED"]


def accelerated(runs, failures, variant, engine, backend):
    """Modelos inteiros no acelerador em todas as execuções da variante, com prova do runtime e saída aceita na calibração.
    Uma queda da variante anula o resultado, mesmo que as outras execuções tenham funcionado."""
    runs = [r for r in runs if r["variant"] == variant]
    if any(f["variant"] == variant and "engine" not in f for f in failures) or sum(not r["sustain"] for r in runs) < MINIMUM_ROUNDS:
        return []
    each = []
    for run in runs:
        found = set()
        each.append(found)
        accepted = {m for b in run["diagnostics"]["backends"] if b["engine"] == engine for m in b.get("compatibleModels", [])}
        for row in run["benchmark"]:
            p = row["placement"]
            if row["engine"] == engine and p.get("effective") == [backend] and p.get("evidence") == "RUNTIME_REPORT" and not p.get("cpuShare") and row["modelId"] in accepted:
                found.add(row["modelId"])
    return sorted(set.intersection(*each))


def gain_verdict(gain):
    better = [g["complete"] and g["proven"] and min(g["runs"]) >= GAIN for g in gain.values()]
    return "FAIL" if not any(better) or not all(g["complete"] for g in gain.values()) else "PASS" if all(better) else "MEASURED"


def conclusions(run):
    """Situação de cada critério físico. MEASURED: houve medição, mas o resultado é parcial e quem verifica decide."""
    context, device = run["context"], run["device"]
    physical = not run["rehearsal"] and context.get("environment") == "PHYSICAL_DEVICE" and context.get("isPoco") is True
    rounds = [r["benchmark"] for r in run["runs"] if r["variant"] == "cpu"]
    enough = len(rounds) >= MINIMUM_ROUNDS and all(f["variant"] != "cpu" for f in run["failures"])
    out = {
        "NE-004.3": gain_verdict(run["armGain"]) if enough else "FAIL",
        "NE-005.5": gain_verdict(run["xnnpackGain"]) if enough else "FAIL",
        **{c: "PASS" if run["accelerated"][c] else "FAIL" for c in ACCELERATORS},
        "NE-016.4": "PASS" if any(run["accelerated"].values()) else "FAIL",
    }
    vendor = (device or {}).get("socVendor")
    for criterion, needed in (("NE-007.4", "QUALCOMM"), ("NE-008.3", "MEDIATEK")):
        if vendor and vendor != needed:
            out[criterion] = "NOT_APPLICABLE"
    launch = (device or {}).get("launchApi")
    out["NE-009.4"] = "NOT_APPLICABLE" if launch is None or launch > OLD_LAUNCH_API else "PASS" if enough else "FAIL"
    rows = [r for rows in rounds for r in rows]
    complete = enough and all("engine" in f for f in run["failures"]) and rows and all(r.get("peakResidentKb") and (r.get("thermalAfter") or {}).get("batteryCelsius") is not None for r in rows)
    out["NE-022.4"] = "FAIL" if not complete else "PASS" if run["energyComplete"] else "MEASURED"
    return out if physical else dict.fromkeys(out, "NOT_PHYSICAL")


def families(summaries, current=lambda commit: True):
    """NG-009: um aparelho cadastrado e bem-sucedido de cada família, medido com o mesmo código de agora."""
    good = {}
    for path, s in summaries:
        c = s["criteria"]
        if s["context"].get("environment") == "PHYSICAL_DEVICE" and s["context"].get("isPoco") is True and not s["rehearsal"] and s["device"] \
                and all("engine" in f for f in s["failures"]) and current(s["commit"]) and c.get("NE-022.4") in ("PASS", "MEASURED"):
            good.setdefault(s["device"]["family"], []).append({"summary": path, "device": s["device"]["name"], "commit": s["commit"]})
    missing = [f for f in FAMILIES if f not in good]
    return {"environment": "PHYSICAL_DEVICE", "isPoco": True, "families": good, "missing": missing, "criteria": {"NG-009": "FAIL" if missing else "PASS"}}


def powered(dump):
    """Ligado a qualquer fonte de energia, segundo `dumpsys battery`."""
    return bool(re.search(r"^\s*\w+ powered: true", dump, re.M))


def freeze(variants, folder):
    """Cópia dos APKs logo após a compilação: outra compilação durante a medição não pode trocar o que é instalado."""
    kept = {}
    for v in variants:
        kept[v] = Path(folder) / f"{v}.apk"
        shutil.copyfile(ROOT / f"neural-sample/build/outputs/apk/{v}/minified/neural-sample-{v}-minified.apk", kept[v])
    return kept


def moved(commit, rehearsal):
    """Motivo pelo qual a medição não pode mais ser atribuída a `commit`, ou None."""
    if git("rev-parse", "HEAD") != commit:
        return "o commit mudou durante a medição"
    return "o código mudou durante a medição" if not rehearsal and git("status", "--porcelain", "--", *SOURCES) else None


def collect(serial, variant, apk, folder, sustain, number):
    """Uma execução em processo novo. Se o aplicativo cair, roda de novo: a proteção deve desativar o acelerador e a CPU atender."""
    package = PACKAGE + ("" if variant == "cpu" else f".{variant}")
    command = ["env", f"PACKAGE={package}", f"SUSTAIN={sustain}", f"ROUND={number}", "bash", "scripts/neural_sample.sh", serial, str(apk), str(folder), str(900 + (sustain + 120) * 8 if sustain else 900)]
    folder.mkdir(parents=True, exist_ok=True)
    label = f"{variant}, {'carga prolongada' if sustain else f'rodada {number + 1}'}"
    ok = step(label, command, folder / "run.log", serial)
    crash = None if ok else (folder / "run.log").read_text("utf-8", "replace").strip().splitlines()[-1:]
    recovered = None if ok else step(f"{label}: nova abertura depois da falha", command, folder / "recovery.log", serial)
    log = folder / "logcat-homologation.txt"
    if log.exists():
        log.write_text(log.read_text("utf-8", "replace").replace(serial, "<aparelho>"), "utf-8")
    if not ok and not recovered:
        return None, {"variant": variant, "round": number, "error": crash, "recovered": False}
    data = {"variant": variant, "round": number, "sustain": sustain, "apkSha256": digest(apk),
            "benchmark": json.loads((folder / "neural-benchmark.json").read_text("utf-8")), "diagnostics": json.loads((folder / "neural-diagnostics.json").read_text("utf-8"))}
    return data, None if ok else {"variant": variant, "round": number, "error": crash, "recovered": True}


def missed(run, folder):
    """Medições que o aplicativo tentou e não conseguiu, com o motivo."""
    return [{"variant": run["variant"], "round": run["round"], "engine": m["engine"], "modelId": m["modelId"], "error": m["error"]}
            for m in json.loads((folder / "neural-failures.json").read_text("utf-8"))]


def summarize(runs, failures, device, rehearsal, commit):
    timed = [r for r in runs if not r["sustain"]]
    cpu = [r["benchmark"] for r in timed if r["variant"] == "cpu"]
    contexts = [row["context"] for r in runs for row in r["benchmark"]]
    if not contexts:
        raise SystemExit("Nenhuma medição foi entregue.")
    if len({(c["environment"], c["deviceModel"], c["systemBuild"], c.get("isPoco", False)) for c in contexts}) != 1:
        raise SystemExit("As medições vieram de aparelhos ou sistemas diferentes: nada vale")
    loads = [row for r in runs for row in r["benchmark"] if row.get("sustained")]
    energy = [{"variant": r["variant"], "engine": row["engine"], "modelId": row["modelId"], "mwhPer1000": row["energyMwhPer1000"], "idleMw": row["context"].get("conditions", {}).get("repousoMw"),
               **row["sustained"]} for r in runs for row in r["benchmark"] if row.get("sustained") and row.get("energyMwhPer1000")]
    run = {
        "context": {k: contexts[0].get(k, False) for k in ("environment", "deviceModel", "systemBuild", "engineVersion", "isPoco")}, "rehearsal": rehearsal, "device": device, "commit": commit,
        "failures": failures, "armGain": gains(cpu, "referencia-basica", "referencia-kotlin", native_kernel, optional=True), "xnnpackGain": gains(cpu, "litert-builtin", "litert-xnnpack", optimized),
        "accelerated": {c: accelerated(runs, failures, *pair) for c, pair in ACCELERATORS.items()}, "energy": energy,
        # Todos os motores que passaram pela carga prolongada precisam ter o consumo, em todas as variantes.
        "energyComplete": bool(loads) and len(energy) == len(loads),
        "peakBatteryCelsius": max((t["batteryCelsius"] for r in runs for row in r["benchmark"] for t in (row.get("thermalBefore"), row.get("thermalAfter"), {"batteryCelsius": (row.get("sustained") or {}).get("peakBatteryCelsius")}) if t and t.get("batteryCelsius")), default=None),
        "runs": timed,
    }
    run["criteria"] = conclusions(run)
    # As medições completas ficam nos arquivos de cada rodada.
    run["runs"] = [{k: r[k] for k in ("variant", "round", "apkSha256")} for r in runs]
    return run


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serial")
    p.add_argument("--rounds", type=int, default=MINIMUM_ROUNDS)
    p.add_argument("--sustain-seconds", type=int, default=60, help="carga prolongada por motor, de 30 a 300; 0 dispensa consumo")
    p.add_argument("--qnn", metavar="VERSÃO", help="inclui com.qualcomm.qti:qnn-runtime nessa versão e aceita a licença da Qualcomm")
    p.add_argument("--variants", default="", help="separadas por vírgula; padrão: cpu, gpu e a NPU do processador")
    p.add_argument("--families", action="store_true", help="só consolida NG-009")
    p.add_argument("--rehearsal", action="store_true", help="aceita emulador; nunca gera evidência física")
    p.add_argument("--skip-build", action="store_true", help="usa os APKs já compilados; só em ensaio")
    p.add_argument("--out", help="pasta de saída")
    a = p.parse_args()
    if a.families:
        found = [(str(f.relative_to(ROOT)), json.loads(f.read_text("utf-8"))) for f in sorted(REPORTS.glob("*/summary.json"))]
        dirty = git("status", "--porcelain", "--", *SOURCES)

        def current(commit):
            """O código medido é o mesmo de agora; um commit só de documentos não invalida a medição."""
            return not dirty and subprocess.run(["git", "diff", "--quiet", commit, "HEAD", "--", *SOURCES], cwd=ROOT, capture_output=True).returncode == 0
        result = families(found, current)
        REPORTS.mkdir(parents=True, exist_ok=True)
        (REPORTS / "families.json").write_text(json.dumps(result, ensure_ascii=False, indent=1) + "\n", "utf-8")
        print(f"NG-009: {result['criteria']['NG-009']}; faltam: {', '.join(result['missing']) or 'nenhuma'}")
        return 1 if result["missing"] else 0
    if not a.rehearsal and a.rounds < MINIMUM_ROUNDS:
        p.error(f"--rounds precisa ser pelo menos {MINIMUM_ROUNDS}")
    if a.sustain_seconds and not 30 <= a.sustain_seconds <= 300 and not a.rehearsal:
        p.error("--sustain-seconds precisa ficar entre 30 e 300")
    adb = Device(choose(a.serial))
    serial = adb.base[2]
    emulator = (adb.prop("ro.kernel.qemu") == "1" or adb.prop("ro.boot.qemu") == "1" or serial.startswith("emulator-")
                or any(v in adb.prop("ro.hardware").lower() for v in VIRTUAL) or not adb.prop("ro.product.cpu.abi").startswith("arm"))
    if emulator and not a.rehearsal:
        raise SystemExit("Isto é um emulador. A homologação exige aparelho físico; use --rehearsal só para ensaiar.")
    if not emulator:
        if a.skip_build:
            raise SystemExit("--skip-build só vale em ensaio: a evidência precisa vir da compilação do commit atual.")
        if git("status", "--porcelain", "--", *SOURCES):
            raise SystemExit("Há mudança não gravada no código. Grave ou descarte antes de homologar.")
    device = identify(adb.prop("ro.product.model"), adb.prop("ro.product.device"), json.loads(CATALOG.read_text("utf-8")))
    vendor = (device or {}).get("socVendor")
    variants = [v for v in a.variants.split(",") if v] or ["cpu", "gpu", *({"QUALCOMM": ["qualcomm"], "MEDIATEK": ["mediatek"]}.get(vendor, []))]
    if set(variants) - {"cpu", "gpu", "qualcomm", "mediatek"}:
        p.error("variante desconhecida")
    if "qualcomm" in variants and not a.qnn:
        print("Sem --qnn a NPU Qualcomm não executa: o runtime tem licença proprietária e a decisão é do proprietário.")
    codename = re.sub(r"[^a-z0-9_-]", "", adb.prop("ro.product.device").lower()) or "aparelho"
    out = Path(a.out).resolve() if a.out else REPORTS / (f"ensaio-{codename}" if emulator else codename)
    out.mkdir(parents=True, exist_ok=True)
    (out / "summary.json").unlink(missing_ok=True)  # o resumo de outra medição não pode sobreviver a uma que falhe
    commit = git("rev-parse", "HEAD")
    if not a.skip_build:
        flags = (["-Ppoco.emulator=true"] if emulator else []) + ([f"-Ppoco.qnn={a.qnn}"] if a.qnn else [])
        if not step("compilar os APKs de teste", ["./gradlew", *flags, *(f":neural-sample:assemble{v.capitalize()}Minified" for v in variants), "--console=plain"], out / "build.log"):
            raise SystemExit(1)
    runs, failures = [], []
    adb.shell("dumpsys battery reset", check=False)  # um estado simulado de bateria falsearia o consumo
    plugged = powered(adb.shell("dumpsys battery", check=False))
    jobs = [(v, n, 0) for n in range(a.rounds) for v in variants] + [(v, 0, a.sustain_seconds) for v in variants if a.sustain_seconds]
    with tempfile.TemporaryDirectory() as kept:
        apks = freeze(variants, kept)
        for variant, number, sustain in jobs:
            folder = out / variant / ("carga" if sustain else f"r{number + 1}")
            data, failure = collect(serial, variant, apks[variant], folder, sustain, number)
            runs += [data] if data else []
            failures += missed(data, folder) if data else []
            failures += [failure] if failure else []
            if reason := moved(commit, emulator):
                raise SystemExit(f"Medição descartada: {reason}")
    run = summarize(runs, failures, device, bool(emulator), commit)
    (out / "summary.json").write_text(json.dumps(run, ensure_ascii=False, indent=1) + "\n", "utf-8")
    for v in variants:
        subprocess.run([*adb.base, "uninstall", PACKAGE + ("" if v == "cpu" else f".{v}")], capture_output=True)

    print(f"\n{run['context']['deviceModel']} | {run['context']['environment']} | {(device or {}).get('name', 'fora do catálogo')}")
    if a.sustain_seconds and not run["energy"]:
        print("Consumo não medido: " + ("o aparelho está na tomada ou no USB. Ligue a depuração por Wi-Fi, tire o cabo e rode de novo." if plugged else "o medidor da bateria não informou ou não teve resolução."))
    for criterion, result in run["criteria"].items():
        print(f"  {criterion}: {result}")
    if emulator:
        print("Ensaio em emulador: nada disto é evidência física.")
        return 0
    label = f"{run['context']['deviceModel']} / {run['context']['systemBuild']}"
    shown = (out / "summary.json").relative_to(ROOT) if out.is_relative_to(ROOT) else out / "summary.json"
    print("\nPara registrar o que passou, depois de conferir o resumo (o verificador não pode ser quem implementou):")
    for criterion, result in run["criteria"].items():
        if result == "PASS":
            print(f'python3 -m orchestration req-set {criterion} --agent <verificador> --state VERIFIED --evidence physical:{shown} --device "{label}"')
    return 1 if failures or "FAIL" in run["criteria"].values() else 0


if __name__ == "__main__":
    sys.exit(main())
