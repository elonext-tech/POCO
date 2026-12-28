#!/usr/bin/env python3
"""Gera a matriz de componentes dos pilares 02 a 07 a partir do registro: python3 tools/report/matrix.py [--check]"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from orchestration.dashboard import collect  # noqa: E402
from orchestration.paths import Paths  # noqa: E402
from orchestration.store import Store  # noqa: E402

STATES = {"NOT_STARTED": "Não iniciado", "IN_PROGRESS": "Em implementação", "IMPLEMENTED": "Implementado", "TESTED": "Em validação",
          "VERIFIED": "Validado", "BLOCKED": "Bloqueado", "FAILED": "Bloqueado"}


OUTPUT = {"02": "docs/neural/MATRIX.md", "03": "docs/instant/MATRIX.md", "04": "docs/thermal/MATRIX.md", "05": "docs/memory/MATRIX.md", "06": "docs/battery/MATRIX.md", "07": "docs/voice/MATRIX.md"}


def main() -> int:
    paths = Paths(ROOT)
    pillars = {p["id"]: p for p in collect(paths, Store(paths).load())["pillars"]}
    # Lista, e não gerador: todos os arquivos são escritos mesmo que um difira.
    return max([write(pillars[number], ROOT / output) for number, output in OUTPUT.items()])


def write(pillar: dict, path: Path) -> int:
    lines = ["# Matriz dos componentes", "", "Gerada por `python3 tools/report/matrix.py` a partir do registro. Não edite à mão.", "",
             "Implementação e homologação são contagens separadas. Um critério que exige aparelho físico só conta com evidência do aparelho.", "",
             "| Componente | Responsável | Depende de | Implementação | Homologação | Estado |", "|---|---|---|---|---|---|"]
    details = []
    for c in pillar["components"]:
        s, d = c["summary"], c.get("details") or {}
        lines.append(f"| {c['id']} {c['title']} | {d.get('responsible', '')} | {', '.join(x[3:] for x in d.get('dependsOn', [])) or 'nenhum'} | "
                     f"{s['implemented']}/{s['total']} | {s['verified']}/{s['total']} | {STATES[c['state']]} |")
        details += ["", f"## {c['id']} {c['title']}", "", "| Critério | Estado | Código | Testes | Evidência |", "|---|---|---|---|---|"]
        for r in c["criteria"]:
            cell = lambda items: "<br>".join(f"`{i}`" for i in items) or "nenhum"  # noqa: E731
            state = "Bloqueado: exige aparelho físico" if r["state"] == "BLOCKED" and r.get("needsPhysicalDevice") else STATES[r["state"]]
            details.append(f"| {r['id']} {r['title']} | {state} | {cell(r['implementation'])} | {cell(r['tests'])} | {cell(e['path'] for e in r['evidence'])} |")
    text = "\n".join(lines + details) + "\n"
    if "--check" in sys.argv[1:]:
        return 0 if path.exists() and path.read_text("utf-8") == text else 1
    path.write_text(text, "utf-8")
    print(path.relative_to(ROOT))
    return 0


if __name__ == "__main__":
    sys.exit(main())
