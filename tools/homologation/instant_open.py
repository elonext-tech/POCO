#!/usr/bin/env python3
"""Mede, com repetição, o despacho de comandos que abrem outra tela. O benchmark do aplicativo não os inclui, porque eles o tiram da frente.

Uso: python3 tools/homologation/instant_open.py --serial SERIAL --out pasta [--rounds 20] ["Abre a câmera" ...]
Na repetição o reconhecimento sai do cache e some da conta; o tempo dele vem do benchmark. O pacote de teste já precisa estar instalado. Emulador fica identificado no resultado e nunca vale como aparelho físico.
"""
import argparse
import json
import re
import time
from pathlib import Path

from instant_physical import DISPATCH_US, PACKAGE, RECOGNITION_US, Device, git, speak


def percentile(values, share):
    ordered = sorted(values)
    return ordered[max(0, -(-len(ordered) * share // 100) - 1)]


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serial", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--rounds", type=int, default=20)
    p.add_argument("--warmup", type=int, default=3)
    p.add_argument("--recover", action="store_true", help="refaz a conta com os resultados que ainda estão no log")
    p.add_argument("phrases", nargs="*", default=["Abre a câmera", "Abre configurações"])
    a = p.parse_args()
    adb, number, rows = Device(a.serial), 5000, []
    if a.recover:
        log = dict(re.findall(r"RESULT (\d+) (\{.*\})", adb.shell("logcat -d -s PocoInstantSample:I")))
        speak_ = lambda _, n, __: json.loads(log[str(n)])  # noqa: E731
    else:
        speak_ = speak
        adb.shell(f"am force-stop {PACKAGE}")
        adb.shell("logcat -c", check=False)
    for turn in range(a.warmup + a.rounds):
        for text in a.phrases:
            number += 1
            result = speak_(adb, number, text)
            if turn >= a.warmup:
                rows.append({"text": text, **result})
            time.sleep(0 if a.recover else 1)
    # Todas as amostras entram; falha não é descartada.
    def summary(some):
        good = [r for r in some if r["state"] in ("DONE", "DISPATCHED")]
        stage = lambda name: [r["stagesUs"][name] for r in good if name in r["stagesUs"]]  # noqa: E731
        return {"samples": len(some), "failures": len(some) - len(good),
                **{name: {"p50Us": percentile(v, 50), "p95Us": percentile(v, 95), "maxUs": max(v)} for name in ("RECOGNITION", "DISPATCH") if (v := stage(name))}}
    total = summary(rows)
    out = {"commit": git("rev-parse", "HEAD"), "sdk": int(adb.prop("ro.build.version.sdk")), "environment": "EMULATOR" if a.serial.startswith("emulator-") else "DEVICE",
           "warmup": a.warmup, "all": total, "byPhrase": {t: summary([r for r in rows if r["text"] == t]) for t in a.phrases}, "rows": rows}
    out["met"] = not total["failures"] and total.get("RECOGNITION", {"p95Us": 0})["p95Us"] <= RECOGNITION_US and total["DISPATCH"]["p95Us"] <= DISPATCH_US
    Path(a.out).mkdir(parents=True, exist_ok=True)
    (Path(a.out) / "abertura.json").write_text(json.dumps(out, ensure_ascii=False, indent=1) + "\n", "utf-8")
    print(json.dumps({k: out[k] for k in ("sdk", "all", "byPhrase", "met")}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
