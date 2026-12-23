"""HANDOFF.md and the short context printed when a session starts."""
from __future__ import annotations

from . import rules
from .paths import Paths, pillar_title
from .resources import leases
from .store import git
from .sync import write_if_changed

COMMANDS = ("./gradlew :core:test :engine:testDebugUnitTest :engine:assembleRelease",
            "python3 -m unittest discover -s tests/orchestration", "bash scripts/verify.sh",
            "python3 -m orchestration validate", "python3 -m orchestration gate")


def next_action(paths: Paths, state: dict) -> str:
    if state["note"]:
        return state["note"]
    active = [t for t in state["tasks"].values() if t["state"] == "IN_PROGRESS"]
    if active:
        task = min(active, key=lambda t: (t["priority"], t["id"]))
        return f"Continuar {task['id']} ({task['agent']}): {task['title']}"
    items = [i for i in rules.view(paths, state, state["currentPillar"]) if i["mandatory"] and not i.get("derivedFrom")]
    for wanted, text in (("FAILED", "Corrigir"), ("IN_PROGRESS", "Concluir"), ("NOT_STARTED", "Implementar"),
                         ("IMPLEMENTED", "Testar"), ("TESTED", "Verificar com outro agente"),
                         ("BLOCKED", "Resolver o bloqueio de")):
        for item in items:
            if item["state"] == wanted or (wanted == "FAILED" and item["invalid"]):
                return f"{text} {item['id']}: {item['title']}"
    return "Requisitos verificados: rodar o gate, a auditoria independente e pedir a aprovação do proprietário"


def facts(paths: Paths, state: dict, number: str | None = None) -> dict:
    number = number or state["currentPillar"]
    items = rules.view(paths, state, number)
    return {"pillar": number, "title": pillar_title(number), "summary": rules.summarize(items), "items": items,
            "branch": git(paths.root, "branch", "--show-current") or "desconhecida",
            "commit": git(paths.root, "log", "-1", "--format=%h %s") or "sem commit",
            "tasks": [t for t in state["tasks"].values() if t["pillar"] == number],
            "issues": [i for i in state["issues"].values() if i["pillar"] == number and i["status"] == "OPEN"],
            "leases": leases(paths), "next": next_action(paths, state)}


def short(paths: Paths, state: dict) -> str:
    f = facts(paths, state)
    s = f["summary"]
    lines = [f"POCO CORE | pilar {f['pillar']} {f['title']} | implementação {s['implementationPercent']}% | "
             f"homologação {s['homologationPercent']}% ({s['verified']}/{s['mandatory']})",
             f"Próxima ação: {f['next']}"]
    lines += [f"Em andamento: {t['id']} {t['agent']} {t['title']}" for t in f["tasks"] if t["state"] == "IN_PROGRESS"]
    lines += [f"Aberto: {i['id']} {i['title']}" for i in f["issues"][:5]]
    lines.append("Regras: CLAUDE.md. Estado completo: HANDOFF.md. Pilar antecipado aceita desenvolvimento, não aprovação.")
    return "\n".join(lines)


def _list(rows: list[str], empty: str) -> str:
    return "\n".join(f"- {' '.join(r.split())}" for r in rows) if rows else empty


def pending_of(items: list[dict]) -> list[str]:
    pending: dict[str, dict[str, list[str]]] = {}
    for i in items:
        if i["mandatory"] and (i["state"] != "VERIFIED" or i["invalid"]):
            label = "INVALIDADO" if i["invalid"] else i["state"]
            pending.setdefault(i["component"], {}).setdefault(label, []).append(i["id"].split(".")[-1])
    return [f"{k}: " + "; ".join(f"{name} {', '.join(ids)}" for name, ids in groups.items()) for k, groups in pending.items()]


def anticipated(paths: Paths, state: dict) -> str:
    """Pillars opened for development before the gate; their homologation stays blocked."""
    out = ""
    for number, info in state["pillars"].items():
        if info["status"] != "ANTICIPATED":
            continue
        f = facts(paths, state, number)
        s = f["summary"]
        out += f"""
## Pilar {number} {f['title']}: desenvolvimento antecipado

O proprietário autorizou antecipar o desenvolvimento. A aprovação continua dependendo do pilar {state['currentPillar']}.

- Implementação: {s['implementationPercent']}% ({s['implemented']}/{s['mandatory']} obrigatórios)
- Homologação: {s['homologationPercent']}% ({s['verified']}/{s['mandatory']} obrigatórios)
- Tarefas em andamento: {'; '.join(f"{t['id']} {t['agent']}: {t['title']}" for t in f['tasks'] if t['state'] == 'IN_PROGRESS') or 'nenhuma'}
- Bloqueios abertos: {'; '.join(f"{i['id']} {i['title']}" for i in f['issues']) or 'nenhum'}

Pendências por componente:

{_list(pending_of(f['items']), 'Nenhuma.')}
"""
    return out


def render(paths: Paths, state: dict) -> str:
    f = facts(paths, state)
    s, items = f["summary"], f["items"]
    by_state = {name: [i for i in items if i["state"] == name] for name in rules.STATES}
    approved = [f"{t['id']} {t['title']} ({t['agent']})" for t in f["tasks"] if t["approval"] == "APPROVED"]
    approved += [f"{i['id']} {i['title']}" for i in by_state["VERIFIED"] if not i["invalid"]]
    evidence = sorted({f"`{e['path']}` ({e['kind']})" for i in items for e in i["evidence"]}
                      | {f"`{r['evidence']}` (testes {r['suite']})" for r in state["suites"].values() if r["evidence"]})
    blockers = [f"{i['id']} [{'obrigatório' if i['mandatory'] else 'não obrigatório'}] {i['title']}" for i in f["issues"]]
    blockers += [f"{i['id']} BLOCKED: {i['result'] or '; '.join(i['limitations'])}" for i in by_state["BLOCKED"]]
    running = [f"{t['id']} {t['agent']}: {t['title']} (desde {t['startedAt']}"
               f"{'' if t['id'] in f['leases'] else '; sem lease ativo nesta máquina'})"
               for t in f["tasks"] if t["state"] == "IN_PROGRESS"]
    waiting = [f"{t['id']} {t['title']}" for t in f["tasks"] if t["state"] == "WAITING"]
    suites = [f"{r['suite']}: {r['passed']} ok, {r['failed']} falhas, {r['skipped']} pulados ({r['at']})"
              for r in state["suites"].values()]
    return f"""# HANDOFF

Gerado por `python3 -m orchestration handoff` (evento {state['seq']}, {state['updatedAt']}). Não edite à mão.

| Campo | Valor |
|---|---|
| Pilar | {f['pillar']} {f['title']} ({state['pillars'][f['pillar']]['status']}) |
| Branch | `{f['branch']}` |
| Commit na geração | `{f['commit'].replace('|', '/').replace('`', '')}` |
| Última atividade | {state['updatedAt']} |
| Implementação | {s['implementationPercent']}% ({s['implemented']}/{s['mandatory']} obrigatórios) |
| Homologação | {s['homologationPercent']}% ({s['verified']}/{s['mandatory']} obrigatórios) |

## Próxima ação

{f['next']}

## Em andamento

{_list(running, 'Nenhuma tarefa em andamento.')}

## Tarefas em espera

{_list(waiting, 'Nenhuma.')}

## Bloqueios e bugs abertos

{_list(blockers, 'Nenhum registrado.')}

## Aprovado

{_list(approved, 'Nada aprovado ainda.')}

## Pendências por componente

{_list(pending_of(items), 'Nenhuma.')}
{anticipated(paths, state)}
## Testes (última execução registrada)

{_list(suites, 'Nenhuma execução registrada.')}

## Evidências

{_list(evidence, 'Nenhuma registrada.')}

## Reproduzir

```bash
{chr(10).join(COMMANDS)}
```
"""


def write(paths: Paths, state: dict) -> None:
    write_if_changed(paths.handoff, render(paths, state))
