#!/usr/bin/env python3
"""Gera PILLAR_01_ACCEPTANCE.md a partir do registro. Não decide nada: só mostra o que está gravado."""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from orchestration import gate, rules  # noqa: E402
from orchestration.paths import Paths  # noqa: E402
from orchestration.store import Store  # noqa: E402


def cell(text) -> str:
    return str(text).replace("|", "/").replace("\n", " ") or "-"


def main() -> None:
    paths = Paths()
    state = Store(paths).load()
    document = rules.load_requirements(paths, "01")
    items = rules.view(paths, state, "01")
    total = rules.summarize(items)
    missing = gate.missing_items(paths, state, "01")
    titles = {c["id"]: c["title"] for c in document["components"]}
    out = ["# Aceite do pilar 01: POCO Engine", "", "> Gerado por `tools/report/acceptance.py` a partir do registro. Não edite à mão.", ""]
    out.append("**Situação: APROVADO.**" if not missing else
               f"**Situação: não aprovado.** Faltam {len(missing)} itens; o pilar 02 continua bloqueado.")
    out += ["", f"- Implementação: {total['implementationPercent']}% ({total['implemented']} de {total['mandatory']} critérios obrigatórios)",
            f"- Homologação: {total['homologationPercent']}% ({total['verified']} de {total['mandatory']})", "", "## O que falta", ""]
    out += [f"- {m}" for m in missing] or ["Nada."]
    out += ["", "## Componentes", "", "| ID | Componente | Critérios | Verificados | Bloqueados |", "|---|---|---|---|---|"]
    for cid, title in titles.items():
        mine = [i for i in items if i["component"] == cid]
        ok = sum(i["state"] == "VERIFIED" and not i["invalid"] for i in mine)
        blocked = ", ".join(i["id"] for i in mine if i["state"] == "BLOCKED") or "-"
        out.append(f"| {cid} | {title} | {len(mine)} | {ok} | {blocked} |")
    out += ["", "## Critérios", "", "| ID | Critério | Estado | Testes | Evidência | Limitação |", "|---|---|---|---|---|---|"]
    for i in items:
        files = ", ".join(f"`{e['path']}` ({e['kind']})" for e in i["evidence"])
        note = "; ".join([*i["limitations"], *([i["result"]] if i["result"] and i["state"] in ("BLOCKED", "FAILED") else [])])
        out.append(f"| {i['id']} | {cell(i['title'])} | {i['state']} | {cell(', '.join(i['tests']))} | {cell(files)} | {cell(note)} |")
    (ROOT / "PILLAR_01_ACCEPTANCE.md").write_text("\n".join(out) + "\n", "utf-8")
    print(f"itens pendentes: {len(missing)}")


if __name__ == "__main__":
    main()
