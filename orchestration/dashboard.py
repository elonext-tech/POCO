"""Builds dashboard/data.js from the registry and serves the panel on localhost."""
from __future__ import annotations

import functools
import http.server
import json

from . import gate, rules
from .paths import SLUGS, Paths, pillar_title
from .resources import MAX_AGENTS, metrics
from .store import Store, git
from .sync import write_if_changed

HISTORY = 120
NAMES = {"NOT_STARTED": "não iniciado", "IN_PROGRESS": "em andamento", "IMPLEMENTED": "implementado", "TESTED": "testado",
         "VERIFIED": "verificado", "BLOCKED": "bloqueado", "FAILED": "falhou", "WAITING": "em espera", "DONE": "concluída",
         "CANCELLED": "cancelada", "OPEN": "aberto", "RESOLVED": "resolvido", "APPROVED": "aprovada", "REJECTED": "rejeitada"}


def _describe(event: dict) -> str:
    d, kind = event["data"], event["type"]
    if kind == "requirement.set":
        groups: dict[str, list[str]] = {}
        for i in d["items"]:
            groups.setdefault(i["state"], []).append(i["id"])
        return "; ".join(f"{', '.join(ids[:6])}{f' e mais {len(ids) - 6}' if len(ids) > 6 else ''}: {NAMES[s]}"
                         for s, ids in groups.items())
    return {"registry.init": lambda: "Registro criado",
            "criteria.locked": lambda: f"Critérios do pilar {d['pillar']} travados ({d['count']})",
            "task.saved": lambda: f"{d['id']} {NAMES[d['state']]}: {d['title']}",
            "test.recorded": lambda: f"{d['suite']}: {d['passed']} ok, {d['failed']} falhas, {d['skipped']} pulados",
            "issue.saved": lambda: f"{d['id']} {NAMES[d['status']]}: {d['title']}",
            "audit.recorded": lambda: f"Auditoria {d['scope']}: {NAMES[d['verdict']]}",
            "docs.declared": lambda: f"{len(d['paths'])} documentos obrigatórios declarados",
            "owner.approved": lambda: f"Proprietário aprovou o pilar {d['pillar']}",
            "pillar.anticipated": lambda: f"Proprietário autorizou antecipar o desenvolvimento do pilar {d['pillar']}",
            "pillar.unlocked": lambda: f"Pilar {d['pillar']} liberado",
            "state.restored": lambda: f"Estado restaurado para o evento {d['toSeq']}",
            "note.set": lambda: f"Próxima ação: {d['text']}",
            "files.changed": lambda: f"{len(d['files'])} arquivo(s) alterado(s)"}[kind]()


def optional(paths: Paths, number: str, name: str):
    """Descriptive files of a pillar (responsible, dependencies, compatibility); they carry no state."""
    path = paths.pillar(number) / name
    return json.loads(path.read_text("utf-8")) if path.exists() else {}


def timing(state: dict, number: str, history: list[dict]) -> dict:
    tasks = [t for t in state["tasks"].values() if t["pillar"] == number and t["startedAt"]]
    return {"startedAt": min([t["startedAt"] for t in tasks] + [h["at"] for h in history], default=None),
            "lastAt": max([t["finishedAt"] or t["startedAt"] for t in tasks], default=None),
            "workedSeconds": sum(t["durationSeconds"] or 0 for t in tasks)}


def collect(paths: Paths, state: dict) -> dict:
    events, _, _ = Store(paths).read_events()
    pillars, totals = [], []
    for number in SLUGS:
        info = state["pillars"][number]
        meta = json.loads((paths.pillar(number) / "pillar.json").read_text("utf-8"))
        items = rules.view(paths, state, number)
        totals.append(rules.summarize(items))
        document = rules.load_requirements(paths, number) or {"components": []}
        details = optional(paths, number, "components.json")
        components = []
        for comp in [*document["components"], {"id": "PG", "title": "Portões do pilar", "ownerCriteria": ""}]:
            mine = [i for i in items if i["component"] == comp["id"]]
            if mine:
                components.append({"id": comp["id"], "title": comp["title"], "ownerCriteria": comp["ownerCriteria"],
                                   "state": rules.rollup(mine), "summary": rules.summarize(mine), "criteria": mine, "details": details.get(comp["id"])})
        audit, reason = rules.pillar_audit(paths, state, number)
        pillars.append({"id": number, "title": pillar_title(number), "status": info["status"],
                        "dependencies": meta["dependencies"], "agents": meta["agents"], "skills": meta["skills"],
                        "summary": totals[-1], "components": components, "time": timing(state, number, info["history"]),
                        "compatibility": optional(paths, number, "compatibility.json"), "approval": info["approval"],
                        "audit": audit, "auditPending": reason, "requiredDocs": info["requiredDocs"],
                        "missing": gate.missing_items(paths, state, number) if info["status"] in rules.WORKABLE else []})
    # Pillars without requirements have no denominator yet, so the global figure is the mean of 20 pillars.
    overall = {k: round(sum(t[k] for t in totals) / len(SLUGS), 1)
               for k in ("implementationPercent", "homologationPercent")}
    log = git(paths.root, "log", "-20", "--format=%h%x1f%cI%x1f%s") or ""
    commits = [dict(zip(("hash", "at", "subject"), line.split("\x1f"))) for line in log.splitlines()]
    return {"seq": state["seq"], "updatedAt": state["updatedAt"], "currentPillar": state["currentPillar"],
            "overall": overall, "pillars": pillars, "tasks": list(state["tasks"].values()),
            "issues": list(state["issues"].values()), "suites": [{k: v for k, v in r.items() if k != "cases"}
                                                                 for r in state["suites"].values()],
            "runs": state["runs"][-40:], "audits": state["audits"], "commits": commits,
            "resources": dict(metrics(state), maxAgents=MAX_AGENTS),
            "history": [{"seq": e["seq"], "at": e["at"], "actor": e["actor"], "type": e["type"],
                         "text": _describe(e)} for e in events[-HISTORY:][::-1]]}


def build(paths: Paths, state: dict) -> dict:
    """data.js instead of data.json, so that index.html also opens from file://."""
    data = collect(paths, state)
    text = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
    for char, escaped in (("<", "\\u003c"), (">", "\\u003e"), ("&", "\\u0026"), ("\u2028", "\\u2028"), ("\u2029", "\\u2029")):
        text = text.replace(char, escaped)
    write_if_changed(paths.dashboard / "data.js", f"window.POCO_DATA = {text};\n")
    return data


def read_built(paths: Paths) -> dict | None:
    try:
        text = (paths.dashboard / "data.js").read_text("utf-8")
        return json.loads(text.removeprefix("window.POCO_DATA = ").rstrip().removesuffix(";"))
    except (OSError, ValueError):
        return None


class _Handler(http.server.SimpleHTTPRequestHandler):
    def end_headers(self):
        self.send_header("Cache-Control", "no-store")
        super().end_headers()

    def log_message(self, *args):
        pass


def serve(paths: Paths, port: int) -> None:
    handler = functools.partial(_Handler, directory=str(paths.dashboard))
    with http.server.ThreadingHTTPServer(("127.0.0.1", port), handler) as server:
        print(f"Painel em http://127.0.0.1:{server.server_address[1]}/ (Ctrl+C encerra)", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
