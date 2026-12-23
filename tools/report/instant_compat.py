#!/usr/bin/env python3
"""Compatibilidade prevista do Instant Response por família, calculada do catálogo: python3 tools/report/instant_compat.py [--check]

Só descreve a expectativa pela ficha. O que foi comprovado está nos critérios e no registro.
"""
import json
import sys
from pathlib import Path

from neural_compat import ROOT, span

COLUMNS = ["Família", "Aparelhos", "Android de fábrica (API)", "RAM (GB)", "Linguagem e utilidades", "Aplicativos e telas", "Lanterna", "Volume", "Mídia", "Homologação física"]
NOTE = ("Previsão pela ficha do catálogo, não medição. Os limites de cada aparelho vêm das capacidades medidas pelo POCO Engine, não da letra da família. "
        "Nenhum aparelho POCO foi testado fisicamente.")


def main() -> int:
    devices = json.loads((ROOT / "catalog/poco/poco-catalog.json").read_text("utf-8"))["devices"]
    rows = []
    for family in sorted({d["family"] for d in devices}):
        group = [d for d in devices if d["family"] == family]
        rows.append([family, str(len(group)), span([d["launchApi"] for d in group]), span([r for d in group for r in d["ramGb"] or []]),
                     "prevista", "prevista, com o assistente na tela", "conferida no aparelho", "prevista", "depende do reprodutor", "pendente"])
    table = ["| " + " | ".join(COLUMNS) + " |", "|" + "---|" * len(COLUMNS), *("| " + " | ".join(r) + " |" for r in rows)]
    path = ROOT / "docs/instant/COMPATIBILITY.md"
    start, end = "<!-- previsto:inicio -->", "<!-- previsto:fim -->"
    text = path.read_text("utf-8")
    head, rest = text.split(start)
    built = head + start + "\n" + NOTE + "\n\n" + "\n".join(table) + "\n" + end + rest.split(end)[1]
    data = json.dumps({"note": NOTE, "columns": COLUMNS, "rows": rows}, ensure_ascii=False, indent=1) + "\n"
    target = ROOT / "pillars/03-instant-response/compatibility.json"
    if "--check" in sys.argv[1:]:
        return 0 if "@@" not in text and text == built and target.exists() and target.read_text("utf-8") == data else 1
    path.write_text(built, "utf-8")
    target.write_text(data, "utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
