"""python3 -m orchestration <comando>. Exit: 0 ok, 1 recusado ou incompleto, 2 uso incorreto."""
from __future__ import annotations

import argparse
import datetime as dt
import glob
import json
import re
import sys
import xml.etree.ElementTree as ET

from . import dashboard, gate, handoff, resources, rules
from .integrity import validate_all
from .paths import SLUGS, Paths
from .store import RegistryError, Store, atomic_write, dump, git, now
from .sync import sync

AGENT = re.compile(r"^[a-z][a-z0-9-]{1,63}$")


def agent_name(value: str) -> str:
    """Canonical lowercase-hyphen name; AI-LABS underscore names are accepted."""
    name = value.replace("_", "-")
    if not AGENT.fullmatch(name):
        raise argparse.ArgumentTypeError(f"nome de agente inválido: {value}")
    return name


def head(paths: Paths) -> str | None:
    return git(paths.root, "rev-parse", "--short", "HEAD")


def open_pillar(state: dict, number: str) -> None:
    if state["pillars"][number]["status"] == "LOCKED":
        raise RegistryError(f"Pilar {number} está LOCKED; só o pilar {state['currentPillar']} aceita trabalho")


def next_id(items: dict, prefix: str) -> str:
    return f"{prefix}-{max([int(k.rsplit('-', 1)[1]) for k in items if k.startswith(prefix + '-')], default=0) + 1:04d}"


# -- setup ----------------------------------------------------------------------

def lock_events(paths: Paths, number: str) -> list:
    document = rules.load_requirements(paths, number)
    if not document:
        raise RegistryError(f"Pilar {number} sem requirements.json")
    ids = [c["id"] for c in rules.criteria(document)]
    others = {c["id"] for n in SLUGS if n != number for c in rules.criteria(rules.load_requirements(paths, n) or {"components": [], "gates": []})}
    if len(set(ids)) != len(ids) or others & set(ids):
        raise RegistryError("Ids de requisito repetidos; eles são únicos no projeto inteiro")
    digest, count = rules.criteria_hash(document), len(rules.criteria(document))
    data = json.loads(paths.criteria_lock.read_text("utf-8")) if paths.criteria_lock.exists() else {"schemaVersion": 1, "pillars": {}}
    data["pillars"][number] = {"sha256": digest, "count": count}
    atomic_write(paths.criteria_lock, dump(data))
    return [("criteria.locked", {"pillar": number, "sha256": digest, "count": count})]


def cmd_init(paths, store, a):
    def build(state):
        if state["seq"]:
            raise RegistryError("O registro já existe")
        return [("registry.init", {"currentPillar": "01"}), *lock_events(paths, "01")]
    return store.mutate(build, "cli")


def cmd_criteria_lock(paths, store, a):
    def build(state):
        open_pillar(state, a.pillar)
        if state["pillars"][a.pillar]["criteriaSha256"]:
            raise RegistryError(f"Critérios do pilar {a.pillar} já travados; não podem ser substituídos")
        return lock_events(paths, a.pillar)
    return store.mutate(build, "cli")


# -- tasks ----------------------------------------------------------------------

def cmd_task_start(paths, store, a):
    created = {}

    def build(state):
        open_pillar(state, a.pillar)
        known = {c["id"]: c for c in rules.view(paths, state, a.pillar)}
        if a.requirement and a.requirement not in known:
            raise RegistryError(f"Requisito desconhecido: {a.requirement}")
        component = a.component or (known[a.requirement]["component"] if a.requirement else None)
        if component and component not in {c["component"] for c in known.values()}:
            raise RegistryError(f"Componente desconhecido: {component}")
        same = resources.duplicate(state, a.pillar, a.title, a.requirement, a.role)
        if same:
            raise RegistryError(f"Tarefa duplicada de {same}")
        if a.requirement and a.role == "auditor" and a.agent in rules.executors(state, a.pillar, component):
            raise RegistryError(f"{a.agent} executou trabalho em {component} e não pode auditá-lo")
        pending = [d for d in a.depends if state["tasks"].get(d, {}).get("state") != "DONE"]
        task_id = next_id(state["tasks"], "T")
        running = not pending and resources.acquire(paths, task_id, a.agent)
        if not running and not a.queue:
            why = f"depende de {', '.join(pending)}" if pending else f"limite de {resources.MAX_AGENTS} agentes simultâneos"
            raise RegistryError(f"Tarefa não iniciada: {why} (use --queue para deixar em espera)")
        created.update({
            "id": task_id, "title": a.title, "pillar": a.pillar, "component": component, "requirement": a.requirement,
            "agent": a.agent, "role": a.role, "skills": a.skill, "priority": a.priority, "dependsOn": a.depends,
            "state": "IN_PROGRESS" if running else "WAITING", "createdAt": now(), "startedAt": now() if running else None,
            "finishedAt": None, "durationSeconds": None, "files": [],
            "tests": {"run": 0, "passed": 0, "failed": 0, "skipped": 0}, "bugs": [], "blockers": [], "evidence": [],
            "commit": None, "approval": "PENDING", "result": None, "metrics": dict.fromkeys(resources.METRICS)})
        return [("task.saved", created)]
    try:
        state = store.mutate(build, a.agent)
    except BaseException:
        if created:
            resources.release(paths, created["id"])
        raise
    print(f"{created['id']} {created['state']}")
    return state


def _task_changes(paths, state, a) -> dict:
    task = json.loads(json.dumps(state["tasks"].get(a.id)))
    if not task:
        raise RegistryError(f"Tarefa desconhecida: {a.id}")
    if task["state"] not in ("IN_PROGRESS", "WAITING"):
        raise RegistryError(f"{a.id} já está {task['state']}")
    files = [paths.relative(f) for f in a.file]
    if a.files_from_hook and task["startedAt"]:
        files += [c["file"] for c in read_changes(paths) if c["at"] >= task["startedAt"]]
    task["files"] = sorted({*task["files"], *files})
    for item in a.evidence:
        kind, path = split_evidence(item)
        task["evidence"].append(rules.evidence(paths, {"kind": kind, "path": path, "device": a.device}))
    for suite in a.suite:
        run = state["suites"].get(suite)
        if not run:
            raise RegistryError(f"Suíte sem execução registrada: {suite}")
        for key in ("passed", "failed", "skipped"):
            task["tests"][key] += run[key]
        task["tests"]["run"] = sum(task["tests"][k] for k in ("passed", "failed", "skipped"))
    for key, table in (("bugs", a.bug), ("blockers", a.blocker)):
        missing = [i for i in table if i not in state["issues"]]
        if missing:
            raise RegistryError(f"Registro desconhecido: {', '.join(missing)}")
        task[key] = sorted({*task[key], *table})
    task["commit"] = a.commit or task["commit"]
    task["result"] = a.result or task["result"]
    for key, value in (("tokensIn", a.tokens_in), ("tokensOut", a.tokens_out), ("actionsMinutes", a.actions_minutes)):
        if value is not None:
            task["metrics"][key] = (task["metrics"][key] or 0) + value
    return task


def cmd_task_update(paths, store, a):
    def build(state):
        task = _task_changes(paths, state, a)
        if a.start and task["state"] == "WAITING":
            pending = [d for d in task["dependsOn"] if state["tasks"].get(d, {}).get("state") != "DONE"]
            if pending:
                raise RegistryError(f"{a.id} depende de {', '.join(pending)}")
        if a.start or task["state"] == "IN_PROGRESS":
            if not resources.acquire(paths, a.id, task["agent"]):
                raise RegistryError(f"Limite de {resources.MAX_AGENTS} agentes simultâneos atingido")
            task.update(state="IN_PROGRESS", startedAt=task["startedAt"] or now())
        return [("task.saved", task)]
    return store.mutate(build, a.agent or "cli")


def cmd_task_finish(paths, store, a):
    def build(state):
        task = _task_changes(paths, state, a)
        if a.outcome == "DONE" and task["state"] == "WAITING":
            raise RegistryError(f"{a.id} nunca foi iniciada")
        end = now()
        if task["startedAt"]:
            task["durationSeconds"] = int((dt.datetime.fromisoformat(end) - dt.datetime.fromisoformat(task["startedAt"])).total_seconds())
        task.update(state=a.outcome, finishedAt=end, commit=task["commit"] or head(paths))
        return [("task.saved", task)]
    state = store.mutate(build, a.agent or "cli")
    resources.release(paths, a.id)
    free = resources.MAX_AGENTS - len(resources.leases(paths))
    waiting = [t["id"] for t in state["tasks"].values() if t["state"] == "WAITING"]
    if waiting and free > 0:
        print(f"Em espera, com vaga livre: {', '.join(waiting)} (task-update <id> --start)")
    return state


# -- requirements, tests, audit -------------------------------------------------

def split_evidence(value: str) -> tuple[str, str]:
    kind, sep, path = value.partition(":")
    if not sep:
        raise RegistryError(f"Use tipo:caminho em --evidence ({', '.join(rules.KINDS)})")
    return kind, path


def pillar_of(paths, state, changes: list[dict]) -> str:
    """One batch belongs to one open pillar; ids are unique in the whole project."""
    first = str(changes[0]["id"]).removesuffix("*")
    for number in SLUGS:
        document = rules.load_requirements(paths, number) if state["pillars"][number]["status"] in rules.WORKABLE else None
        if document and any(c["id"].startswith(first) for c in rules.criteria(document)):
            return number
    return state["currentPillar"]


def requirement_events(paths, state, changes: list[dict], agent: str) -> list:
    number = pillar_of(paths, state, changes)
    document = rules.load_requirements(paths, number)
    known = {c["id"]: c for c in rules.criteria(document)} if document else {}
    errors, items, working = rules.criteria_errors(paths, state), {}, json.loads(json.dumps(state))
    for change in changes:
        target = change["id"]
        ids = [k for k in known if k.startswith(target[:-1])] if target.endswith(".*") else [target]
        if not ids or ids[0] not in known:
            errors.append(f"Requisito desconhecido no pilar {number}: {target}")
            continue
        for rid in ids:
            try:
                items[rid] = rules.apply_requirement(paths, working, known[rid], change, agent, number)
                working["requirements"][rid] = items[rid]
            except (RegistryError, ValueError) as error:
                errors.append(str(error))
    if errors:
        raise RegistryError("\n".join(errors))
    return [("requirement.set", {"items": list(items.values())})]


def cmd_req_set(paths, store, a):
    change = {"replace": a.replace, "commit": a.commit or head(paths)}
    for key, value in (("state", a.state), ("implementation", a.impl), ("tests", a.test), ("limitations", a.limitation),
                       ("result", a.result)):
        if value:
            change[key] = value
    if a.evidence:
        change["evidence"] = [dict(zip(("kind", "path"), split_evidence(e)), device=a.device) for e in a.evidence]
    return store.mutate(lambda state: requirement_events(paths, state, [dict(change, id=i) for i in a.ids], a.agent), a.agent)


def cmd_req_apply(paths, store, a):
    with open(a.file, encoding="utf-8") as f:
        changes = json.load(f)
    if not isinstance(changes, list) or not changes or not all(isinstance(c, dict) and "id" in c for c in changes):
        raise RegistryError("O arquivo deve ser uma lista JSON de objetos com 'id'")
    commit = head(paths)
    return store.mutate(lambda state: requirement_events(paths, state, [{"commit": commit, **c} for c in changes], a.agent), a.agent)


def junit(patterns: list[str]) -> dict[str, dict]:
    """Real counts per class from JUnit XML files."""
    cases: dict[str, dict] = {}
    files = sorted({f for p in patterns for f in glob.glob(p, recursive=True)})
    if not files:
        raise RegistryError(f"Nenhum XML encontrado em {', '.join(patterns)}")
    for name in files:
        with open(name, "rb") as f:
            text = f.read()
        if b"<!DOCTYPE" in text or b"<!ENTITY" in text:
            raise RegistryError(f"XML com DTD recusado: {name}")
        for case in ET.fromstring(text).iter("testcase"):
            row = cases.setdefault(case.get("classname") or "?", {"passed": 0, "failed": 0, "skipped": 0})
            kinds = {child.tag for child in case}
            row["failed" if kinds & {"failure", "error"} else "skipped" if "skipped" in kinds else "passed"] += 1
    return cases


def cmd_test_result(paths, store, a):
    if a.junit:
        if any(v is not None for v in (a.passed, a.failed, a.skipped)):
            raise RegistryError("Use --junit ou as contagens manuais, não os dois")
        cases = junit(a.junit)
        counts = {k: sum(c[k] for c in cases.values()) for k in ("passed", "failed", "skipped")}
    else:
        if None in (a.passed, a.failed, a.skipped):
            raise RegistryError("Informe --junit ou --passed, --failed e --skipped")
        cases, counts = {}, {"passed": a.passed, "failed": a.failed, "skipped": a.skipped}
    if not sum(counts.values()):
        raise RegistryError("Nenhum teste executado")
    proof = paths.relative(a.evidence) if a.evidence else None
    if proof and not paths.inside(proof).is_file():
        raise RegistryError(f"Evidência inexistente: {proof}")
    run = {"suite": a.suite, "command": a.command, "environment": a.environment, **counts, "cases": cases,
           "source": "junit" if a.junit else "manual", "evidence": proof, "commit": a.commit or head(paths),
           "durationSeconds": a.duration, "at": now()}
    state = store.mutate(lambda _: [("test.recorded", run)], a.agent)
    print(f"{a.suite}: {counts['passed']} ok, {counts['failed']} falhas, {counts['skipped']} pulados")
    broken = [i["id"] for n in SLUGS if state["pillars"][n]["status"] in rules.WORKABLE
              for i in rules.view(paths, state, n) if i["invalid"]]
    if broken:
        print(f"Requisitos que deixaram de valer: {', '.join(broken)}", file=sys.stderr)
    return state


def cmd_audit_record(paths, store, a):
    def build(state):
        open_pillar(state, a.pillar)
        components = {i["component"] for i in rules.view(paths, state, a.pillar)}
        if a.scope != "pillar" and a.scope not in components and a.scope not in state["tasks"]:
            raise RegistryError(f"Escopo desconhecido: {a.scope}")
        if a.auditor in rules.executors(state, a.pillar, None if a.scope == "pillar" else a.scope):
            raise RegistryError(f"{a.auditor} executou trabalho em {a.scope}: o executor não audita o próprio trabalho")
        task = state["tasks"].get(a.scope)
        if task and task["state"] != "DONE":
            raise RegistryError(f"{a.scope} está {task['state']}; só tarefa concluída é auditada")
        proof = rules.evidence(paths, {"kind": "audit", "path": a.evidence})
        return [("audit.recorded", {"pillar": a.pillar, "scope": a.scope, "auditor": a.auditor, "verdict": a.verdict,
                                    "findings": a.findings, "evidence": proof, "commit": head(paths),
                                    "sourceSha256": rules.source_sha(paths, a.pillar), "at": now()})]
    return store.mutate(build, a.auditor)


def cmd_block(paths, store, a):
    saved = {}

    def build(state):
        if a.resolve:
            issue = dict(state["issues"].get(a.resolve) or {})
            if not issue or issue["status"] != "OPEN":
                raise RegistryError(f"Registro aberto não encontrado: {a.resolve}")
            if not a.note:
                raise RegistryError("--resolve exige --note com a solução")
            issue.update(status="RESOLVED", resolution=a.note, resolvedAt=now())
        else:
            if not a.title:
                raise RegistryError("Informe --title ou --resolve")
            open_pillar(state, a.pillar)
            issue = {"id": next_id(state["issues"], "B" if a.kind == "blocker" else "BUG"), "kind": a.kind,
                     "title": a.title, "pillar": a.pillar, "component": a.component, "mandatory": not a.optional,
                     "status": "OPEN", "openedAt": now(), "resolvedAt": None, "resolution": None}
        saved.update(issue)
        return [("issue.saved", issue)]
    state = store.mutate(build, a.agent or "cli")
    print(f"{saved['id']} {saved['status']}")
    return state


def cmd_docs_set(paths, store, a):
    def build(state):
        open_pillar(state, a.pillar)
        return [("docs.declared", {"pillar": a.pillar, "paths": sorted({paths.relative(d) for d in a.paths})})]
    return store.mutate(build, a.agent or "cli")


def cmd_anticipate(paths, store, a):
    """Opens the next pillar for development only. The current pillar keeps its gate, its criteria and its pending approval."""
    def build(state):
        # Um pilar por vez, em ordem: o seguinte ao último já antecipado, cada um com a autorização literal do proprietário.
        last = max([state["currentPillar"], *(n for n, p in state["pillars"].items() if p["status"] == "ANTICIPATED")])
        if a.pillar not in (last, gate.next_pillar(last)):
            raise RegistryError(f"Só o pilar seguinte a {last} pode ser antecipado")
        if state["pillars"][a.pillar]["status"] != "LOCKED":
            raise RegistryError(f"Pilar {a.pillar} já está {state['pillars'][a.pillar]['status']}")
        return [("pillar.anticipated", {"pillar": a.pillar, "authorization": {"by": "owner", "quote": a.quote,
                                                                              "source": a.source, "at": now()}})]
    return store.mutate(build, "owner")


def cmd_owner_approve(paths, store, a):
    """Records the owner's own words. The PreToolUse hook asks the person before this command runs."""
    def build(state):
        open_pillar(state, a.pillar)
        missing = gate.missing_items(paths, state, a.pillar, with_owner=False)
        if missing:
            raise RegistryError("Aprovação recusada, o gate ainda tem pendências:\n" + "\n".join(missing))
        return [("owner.approved", {"pillar": a.pillar, "approval": {"by": "owner", "quote": a.quote,
                                                                    "source": a.source, "at": now()}})]
    return store.mutate(build, "owner")


# -- continuity -----------------------------------------------------------------

def read_changes(paths: Paths, path=None) -> list[dict]:
    rows = []
    try:
        for line in (path or paths.changes).read_text("utf-8").splitlines():
            try:
                rows.append(json.loads(line))
            except ValueError:
                continue
    except OSError:
        pass
    return rows


def cmd_checkpoint(paths, store, a):
    label = re.sub(r"[^a-z0-9]+", "-", a.label.lower()).strip("-")[:40]
    if not label or label == "auto":
        raise RegistryError("--label precisa de letras ou números e não pode ser 'auto'")
    state = None
    if paths.changes.exists():
        taken = paths.changes.with_suffix(".taken")
        paths.changes.replace(taken)
        files = sorted({r["file"] for r in read_changes(paths, taken)})
        if files:
            state = store.mutate(lambda _: [("files.changed", {"files": files})], "cli")
        taken.unlink()
    print(store.checkpoint(label).relative_to(paths.root))
    return state


def cmd_restore(paths, store, a):
    if not a.name:
        print("\n".join(p.name for p in store.snapshots()) or "Nenhum checkpoint")
        return None
    state = store.restore(a.name, a.agent or "cli")
    print(f"Restaurado; evento {state['seq']}")
    return state


def cmd_progress(paths, store, a):
    state = store.load()
    items = rules.view(paths, state, a.pillar)
    summary = dict(rules.summarize(items), pillar=a.pillar, resources=resources.metrics(state))
    if a.json:
        print(dump(summary), end="")
        return None
    print(f"Pilar {a.pillar}: implementação {summary['implementationPercent']}% ({summary['implemented']}/{summary['mandatory']})"
          f" | homologação {summary['homologationPercent']}% ({summary['verified']}/{summary['mandatory']})")
    for component in dict.fromkeys(i["component"] for i in items):
        mine = [i for i in items if i["component"] == component]
        s = rules.summarize(mine)
        print(f"  {component:7} {rules.rollup(mine):12} impl {s['implemented']}/{s['mandatory']}  homol {s['verified']}/{s['mandatory']}")
    if summary["invalidated"]:
        print(f"Deixaram de valer: {', '.join(summary['invalidated'])}")
    r = summary["resources"]
    print("Recursos: " + ", ".join(f"{k} {'indisponível' if r[k] is None else r[k]}" for k in resources.METRICS))
    return None


def cmd_handoff(paths, store, a):
    if a.next is not None:
        store.mutate(lambda _: [("note.set", {"text": a.next.strip() or None})], a.agent or "cli")
    state = store.load()
    if a.short:
        print(handoff.short(paths, state))
        return None
    print("HANDOFF.md")
    return state


def cmd_gate(paths, store, a):
    state = store.load()
    missing = gate.missing_items(paths, state, a.pillar)
    if missing:
        print(f"PILAR {a.pillar}: BLOQUEADO, {len(missing)} pendência(s)")
        print("\n".join(missing))
        return 1
    print(f"PILAR {a.pillar}: todas as condições cumpridas")
    following = gate.next_pillar(a.pillar)
    if not a.unlock_next or not following:
        return None

    def build(current):
        if gate.missing_items(paths, current, a.pillar):
            raise RegistryError("O registro mudou durante a verificação; rode o gate de novo")
        if current["pillars"][following]["status"] not in ("LOCKED", "ANTICIPATED"):
            raise RegistryError(f"Pilar {following} já liberado")
        return [("pillar.unlocked", {"completed": a.pillar, "pillar": following})]
    state = store.mutate(build, "gate")
    print(f"Pilar {following} liberado")
    return state


def cmd_validate(paths, store, a):
    errors = validate_all(paths)
    built = dashboard.read_built(paths)
    if not errors and (not built or built["seq"] != store.load()["seq"]):
        errors.append("painel desatualizado: rode dashboard-build")
    print("\n".join(errors) if errors else "Registro válido")
    return 1 if errors else None


def cmd_dashboard_build(paths, store, a):
    print("dashboard/data.js")
    return store.load()


def cmd_dashboard_serve(paths, store, a):
    dashboard.serve(paths, a.port)


def cmd_cache(paths, store, a):
    if a.action == "mark":
        resources.mark(paths, a.key, a.paths)
        return None
    same = resources.unchanged(paths, a.key, a.paths)
    print("sem mudanças" if same else "mudou")
    return None if same else 1


def parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="python3 -m orchestration", description=__doc__)
    sub = p.add_subparsers(dest="cmd", required=True)

    def add(name, func, help_, pillar=False, agent=None):
        c = sub.add_parser(name, help=help_)
        c.set_defaults(func=func)
        if pillar:
            c.add_argument("--pillar", choices=list(SLUGS), default=None, help="padrão: pilar atual")
        if agent is not None:
            c.add_argument("--agent", type=agent_name, required=agent)
        return c

    add("init", cmd_init, "cria o registro e trava os critérios do pilar 01")
    add("criteria-lock", cmd_criteria_lock, "trava os critérios de um pilar liberado", pillar=True)
    c = add("task-start", cmd_task_start, "abre uma tarefa", pillar=True, agent=True)
    c.add_argument("--title", required=True)
    c.add_argument("--component")
    c.add_argument("--requirement")
    c.add_argument("--role", choices=("executor", "auditor", "coordinator"), default="executor")
    c.add_argument("--skill", action="append", default=[])
    c.add_argument("--priority", choices=("P0", "P1", "P2", "P3"), default="P1")
    c.add_argument("--depends", action="append", default=[], metavar="T-0001")
    c.add_argument("--queue", action="store_true", help="deixa em espera quando não há vaga")
    for name, func, help_ in (("task-update", cmd_task_update, "atualiza uma tarefa"),
                              ("task-finish", cmd_task_finish, "encerra uma tarefa")):
        c = add(name, func, help_, agent=False)
        c.add_argument("id")
        for flag in ("--file", "--evidence", "--suite", "--bug", "--blocker"):
            c.add_argument(flag, action="append", default=[])
        c.add_argument("--files-from-hook", action="store_true", help="inclui os arquivos anotados pelo hook PostToolUse")
        c.add_argument("--device")
        c.add_argument("--commit")
        c.add_argument("--result")
        c.add_argument("--tokens-in", type=int)
        c.add_argument("--tokens-out", type=int)
        c.add_argument("--actions-minutes", type=float)
        if name == "task-update":
            c.add_argument("--start", action="store_true", help="inicia uma tarefa em espera")
        else:
            c.add_argument("--outcome", choices=("DONE", "FAILED", "CANCELLED"), default="DONE")
    c = add("req-set", cmd_req_set, "grava estado e provas de requisitos do pilar atual", agent=True)
    c.add_argument("ids", nargs="+", help="PE-001.1, PG-001 ou 'PE-001.*'")
    c.add_argument("--state", choices=rules.STATES)
    for flag in ("--impl", "--test", "--evidence", "--limitation"):
        c.add_argument(flag, action="append", default=[])
    c.add_argument("--device", help="aparelho da evidência physical")
    c.add_argument("--result")
    c.add_argument("--commit")
    c.add_argument("--replace", action="store_true", help="substitui as listas em vez de acrescentar")
    c = add("req-apply", cmd_req_apply, "aplica um lote JSON de requisitos, tudo ou nada", agent=True)
    c.add_argument("file")
    c = add("test-result", cmd_test_result, "registra uma execução real de testes", agent=True)
    c.add_argument("--suite", required=True)
    c.add_argument("--command", required=True)
    c.add_argument("--environment", required=True, choices=("host", "qemu", "emulator", "physical"))
    c.add_argument("--junit", action="append", default=[], metavar="GLOB")
    for flag in ("--passed", "--failed", "--skipped"):
        c.add_argument(flag, type=int)
    c.add_argument("--duration", type=float)
    c.add_argument("--evidence")
    c.add_argument("--commit")
    c = add("audit-record", cmd_audit_record, "registra uma auditoria independente", pillar=True)
    c.add_argument("--auditor", type=agent_name, required=True)
    c.add_argument("--scope", default="pillar", help="pillar, PE-001 ou T-0001")
    c.add_argument("--verdict", choices=("APPROVED", "REJECTED"), required=True)
    c.add_argument("--findings", required=True)
    c.add_argument("--evidence", required=True)
    c = add("block", cmd_block, "abre ou resolve bloqueio ou bug", pillar=True, agent=False)
    c.add_argument("--title")
    c.add_argument("--kind", choices=("blocker", "bug"), default="blocker")
    c.add_argument("--component")
    c.add_argument("--optional", action="store_true", help="não impede o gate")
    c.add_argument("--resolve", metavar="B-0001")
    c.add_argument("--note")
    c = add("docs-set", cmd_docs_set, "declara a lista de documentos obrigatórios", pillar=True, agent=False)
    c.add_argument("paths", nargs="+")
    c = add("owner-approve", cmd_owner_approve, "registra a aprovação do proprietário", pillar=True)
    c.add_argument("--quote", required=True, help="texto literal do proprietário")
    c.add_argument("--source", required=True, help="onde e quando ele aprovou")
    c = add("anticipate", cmd_anticipate, "registra a autorização do proprietário para desenvolver o pilar seguinte antes do gate", pillar=True)
    c.add_argument("--quote", required=True, help="texto literal do proprietário")
    c.add_argument("--source", required=True, help="onde e quando ele autorizou")
    c = add("checkpoint", cmd_checkpoint, "cria um ponto de restauração")
    c.add_argument("--label", required=True)
    c = add("restore", cmd_restore, "lista ou restaura checkpoints", agent=False)
    c.add_argument("name", nargs="?")
    c = add("progress", cmd_progress, "mostra implementação e homologação", pillar=True)
    c.add_argument("--json", action="store_true")
    c = add("handoff", cmd_handoff, "gera HANDOFF.md", agent=False)
    c.add_argument("--short", action="store_true")
    c.add_argument("--next", help="fixa a próxima ação; vazio volta ao cálculo automático")
    c = add("gate", cmd_gate, "verifica se o próximo pilar pode ser liberado", pillar=True)
    c.add_argument("--unlock-next", action="store_true")
    add("validate", cmd_validate, "confere todo o registro")
    add("dashboard-build", cmd_dashboard_build, "gera dashboard/data.js")
    c = add("dashboard-serve", cmd_dashboard_serve, "serve o painel em 127.0.0.1")
    c.add_argument("--port", type=int, default=8765)
    c = add("cache", cmd_cache, "diz se arquivos mudaram desde a última marca")
    c.add_argument("action", choices=("check", "mark"))
    c.add_argument("--key", required=True)
    c.add_argument("paths", nargs="+")
    return p


def main(argv: list[str] | None = None) -> int:
    a = parser().parse_args(argv)
    paths = Paths()
    store = Store(paths)
    try:
        if "pillar" in a and a.pillar is None:
            a.pillar = store.load()["currentPillar"]
        result = a.func(paths, store, a)
        if isinstance(result, dict):
            with store.locked():
                sync(paths, store.load())
            result = None
    except BrokenPipeError:  # the reader (head, less) closed first
        sys.stderr.close()
        return 0
    except (RegistryError, ValueError, OSError, ET.ParseError) as error:
        print(f"RECUSADO: {error}", file=sys.stderr)
        return 1
    finally:
        if not sys.stderr.closed:
            for warning in store.warnings:
                print(f"AVISO: {warning}", file=sys.stderr)
    return result or 0


if __name__ == "__main__":
    raise SystemExit(main())
