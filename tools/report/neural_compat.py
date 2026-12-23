#!/usr/bin/env python3
"""Compatibilidade prevista do Neural Engine por família, calculada do catálogo: python3 tools/report/neural_compat.py

Só descreve a expectativa pela ficha. O que foi comprovado está nos critérios e no registro.
"""
import json
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
COLUMNS = ["Família", "Aparelhos", "Android de fábrica (API)", "RAM (GB)", "Qualcomm", "MediaTek", "Outro ou sem fonte", "CPU de referência", "CPU com XNNPACK", "GPU", "NPU", "Homologação física"]
NOTE = ("Previsão pela ficha do catálogo, não medição. O perfil real é decidido em cada aparelho pelas capacidades medidas, não pela família. "
        "Nenhum aparelho POCO foi testado fisicamente.")


def span(values):
    values = [v for v in values if v is not None]
    return "sem fonte" if not values else f"{min(values)}" if min(values) == max(values) else f"{min(values)} a {max(values)}"


def main():
    catalog = json.loads((ROOT / "catalog/poco/poco-catalog.json").read_text("utf-8"))
    vendor = {s["id"]: s["vendor"] for s in catalog["socs"]}
    rows = []
    for family in sorted({d["family"] for d in catalog["devices"]}):
        devices = [d for d in catalog["devices"] if d["family"] == family]
        makers = Counter(vendor.get(d["soc"], "UNKNOWN") for d in devices)
        known = makers["QUALCOMM"] + makers["MEDIATEK"]
        rows.append([family, str(len(devices)), span([d["launchApi"] for d in devices]), span([r for d in devices for r in d["ramGb"] or []]),
                     str(makers["QUALCOMM"]), str(makers["MEDIATEK"]), str(len(devices) - known),
                     "prevista", "prevista", "depende da calibração", "depende do módulo opcional e do processador", "pendente"])
    (ROOT / "pillars/02-neural-engine/compatibility.json").write_text(
        json.dumps({"note": NOTE, "columns": COLUMNS, "rows": rows}, ensure_ascii=False, indent=1) + "\n", "utf-8")
    table = ["| " + " | ".join(COLUMNS) + " |", "|" + "---|" * len(COLUMNS), *("| " + " | ".join(r) + " |" for r in rows)]
    path = ROOT / "docs/neural/COMPATIBILITY.md"
    start, end = "<!-- previsto:inicio -->", "<!-- previsto:fim -->"
    text = path.read_text("utf-8")
    head, rest = text.split(start)
    path.write_text(head + start + "\n" + NOTE + "\n\n" + "\n".join(table) + "\n" + end + rest.split(end)[1], "utf-8")


if __name__ == "__main__":
    main()
