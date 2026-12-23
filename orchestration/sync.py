"""Files derived from the registry: pillar.json and requirements.json fields, handoff, dashboard."""
from __future__ import annotations

import json

from . import rules
from .paths import SLUGS, Paths, pillar_title
from .store import atomic_write, dump


def write_if_changed(path, text: str) -> None:
    if not path.exists() or path.read_text("utf-8") != text:
        atomic_write(path, text)


def project(paths: Paths, state: dict) -> None:
    """Copy recorded values into the pillar files; criteria text is never touched here."""
    for number in SLUGS:
        path = paths.pillar(number) / "pillar.json"
        if path.exists():
            data = json.loads(path.read_text("utf-8"))
            info = state["pillars"][number]
            data.update(status=info["status"], approval=info["approval"], history=info["history"])
            write_if_changed(path, dump(data))
        document = rules.load_requirements(paths, number)
        if not document:
            continue
        merged = {c["id"]: c for c in rules.view(paths, state, number)}
        for item in [c for comp in document["components"] for c in comp["criteria"]] + document["gates"]:
            item.update({k: merged[item["id"]][k] for k in rules.DYNAMIC})
        write_if_changed(paths.requirements(number), dump(document))


def roadmap(state: dict) -> str:
    rows = "\n".join(f"| {n} | [{pillar_title(n)}](pillars/{slug}/README.md) | {state['pillars'][n]['status']} |"
                     for n, slug in SLUGS.items())
    return f"""# Roadmap

Um pilar por vez, nesta ordem. O seguinte só é liberado por `python3 -m orchestration gate --unlock-next`, com requisitos obrigatórios verificados, testes aprovados, evidências válidas, auditoria independente, documentação completa, nenhum bloqueio obrigatório e aprovação do proprietário.

| Pilar | Nome | Status |
|---|---|---|
{rows}

Tabela gerada a partir do registro. ANTICIPATED: desenvolvimento autorizado pelo proprietário antes do gate; a aprovação continua dependendo do pilar anterior. As especificações dos pilares LOCKED ainda não foram fornecidas.
"""


def sync(paths: Paths, state: dict) -> None:
    from . import dashboard, handoff
    project(paths, state)
    write_if_changed(paths.root / "ROADMAP.md", roadmap(state))
    handoff.write(paths, state)
    dashboard.build(paths, state)
