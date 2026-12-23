"""Pillar gate: lists exactly what is missing. It never changes a criterion."""
from __future__ import annotations

from . import rules
from .integrity import validate_all
from .paths import SLUGS, Paths


def missing_items(paths: Paths, state: dict, pillar: str, with_owner: bool = True) -> list[str]:
    out = [f"[integridade] {e}" for e in validate_all(paths, state)]
    if state["pillars"][pillar]["status"] == "LOCKED":
        return [*out, f"[pilar] {pillar} está LOCKED"]
    if state["pillars"][pillar]["status"] == "ANTICIPATED":
        out.append(f"[pilar] {pillar} foi só antecipado: depende da aprovação do pilar anterior")
    document = rules.load_requirements(paths, pillar)
    if not document or not state["pillars"][pillar]["criteriaSha256"]:
        return [*out, f"[requisitos] pilar {pillar} sem requisitos travados"]
    items = rules.view(paths, state, pillar)
    suites = set()
    for item in items:
        suites |= {t.partition("::")[0] for t in item["tests"]}
        if not item["mandatory"] or item.get("derivedFrom"):
            continue
        if item["state"] != "VERIFIED":
            out.append(f"[requisito] {item['id']} {item['state']}: {item['title']}")
        elif item["invalid"]:
            out.append(f"[requisito] {item['id']} deixou de valer: {'; '.join(item['invalid'])}")
    for suite in sorted(suites):
        run = state["suites"].get(suite)
        if run and run["failed"]:
            out.append(f"[testes] última execução de {suite} tem {run['failed']} falha(s)")
        if run and run["skipped"]:
            out.append(f"[testes] última execução de {suite} tem {run['skipped']} pulado(s)")
    reason = rules.pillar_audit(paths, state, pillar)[1]
    if reason:
        out.append(f"[auditoria] {reason}")
    out += [f"[documentação] {d}" for d in rules.docs_problems(paths, state, document, pillar)]
    for issue in state["issues"].values():
        if issue["pillar"] == pillar and issue["status"] == "OPEN" and issue["mandatory"]:
            out.append(f"[{'bloqueio' if issue['kind'] == 'blocker' else 'bug'}] {issue['id']}: {issue['title']}")
    for task in state["tasks"].values():
        if task["pillar"] == pillar and task["state"] in ("IN_PROGRESS", "WAITING"):
            out.append(f"[tarefa] {task['id']} ainda {task['state']}: {task['title']}")
    if with_owner:
        approval = state["pillars"][pillar]["approval"]
        if not approval:
            out.append("[proprietário] aprovação do proprietário não registrada")
        else:
            audit = rules.pillar_audit(paths, state, pillar)[0]
            if audit and audit["seq"] > approval["seq"]:
                out.append("[proprietário] aprovação anterior à última auditoria")
    return out


def next_pillar(pillar: str) -> str | None:
    numbers = list(SLUGS)
    index = numbers.index(pillar) + 1
    return numbers[index] if index < len(numbers) else None
