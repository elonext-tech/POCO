"""Requirement rules: criteria lock, evidence rules, progress. No function here relaxes a criterion."""
from __future__ import annotations

import json

from .paths import Paths
from .store import RegistryError, canonical, file_sha, sha

STATES = ("NOT_STARTED", "IN_PROGRESS", "IMPLEMENTED", "TESTED", "VERIFIED", "BLOCKED", "FAILED")
IMPLEMENTED = ("IMPLEMENTED", "TESTED", "VERIFIED")
SOURCES = {"01": ("core/src/main", "engine/src/main", "catalog/poco"),
           "02": ("neural-core/src/main", "neural/src/main", "models"),
           "03": ("instant-core/src/main", "instant/src/main"),
           "04": ("thermal-core/src/main", "thermal/src/main"),
           "05": ("memory-core/src/main", "memory/src/main"),
           "06": ("battery-core/src/main", "battery/src/main")}
WORKABLE = ("IN_PROGRESS", "ANTICIPATED")
DYNAMIC = ("state", "implementation", "tests", "result", "commit", "evidence", "limitations")
KINDS = ("physical", "unit", "instrumented", "emulator", "static", "document", "audit")


def load_requirements(paths: Paths, pillar: str) -> dict | None:
    path = paths.requirements(pillar)
    return json.loads(path.read_text("utf-8")) if path.exists() else None


def criteria(document: dict) -> list[dict]:
    """Flat list: component criteria, then pillar gates (component = 'PG')."""
    out = [dict(c, component=comp["id"]) for comp in document["components"] for c in comp["criteria"]]
    return out + [dict(g, component="PG") for g in document["gates"]]


def criteria_hash(document: dict) -> str:
    """Hash of what the owner approves: ids, titles, mandatory and the physical-device demand."""
    comps = [[c["id"], c["title"], c["ownerCriteria"]] for c in document["components"]]
    items = [[c["id"], c["title"], c["mandatory"], c["needsPhysicalDevice"], c.get("derivedFrom")]
             for c in criteria(document)]
    return sha(canonical([comps, items]))


def criteria_errors(paths: Paths, state: dict) -> list[str]:
    """Criteria must match both the lock file and the hash recorded in the event log."""
    try:
        lock = json.loads(paths.criteria_lock.read_text("utf-8"))["pillars"]
    except (OSError, ValueError, KeyError):
        return ["criteria.lock.json ausente ou inválido"]
    errors = []
    for number, info in state["pillars"].items():
        recorded = info["criteriaSha256"]
        locked = lock.get(number, {}).get("sha256")
        if recorded != locked:
            errors.append(f"Pilar {number}: criteria.lock.json difere do registro de eventos")
        if recorded:
            try:
                found = criteria_hash(load_requirements(paths, number))
            except (ValueError, KeyError, TypeError):
                found = None
            if found != recorded:
                errors.append(f"Pilar {number}: critérios alterados em requirements.json")
    return errors


def suite_result(state: dict, ref: str) -> dict | None:
    """Counts for 'suite' or 'suite::Class' in the latest run of that suite."""
    suite, _, case = ref.partition("::")
    run = state["suites"].get(suite)
    if not run:
        return None
    if not case:
        return run
    exact = [v for k, v in run["cases"].items() if k == case or k.rsplit(".", 1)[-1] == case]
    if not exact:
        return None
    return {k: sum(v[k] for v in exact) for k in ("passed", "failed", "skipped")}


def test_problems(state: dict, refs: list[str]) -> list[str]:
    out = [] if refs else ["nenhum teste associado"]
    for ref in refs:
        r = suite_result(state, ref)
        if r is None:
            out.append(f"teste sem execução registrada: {ref}")
        elif r["failed"]:
            out.append(f"{r['failed']} teste(s) falhando em {ref}")
        elif r["skipped"]:
            out.append(f"{r['skipped']} teste(s) pulado(s) em {ref} (pulado não é aprovado)")
        elif not r["passed"]:
            out.append(f"nenhum teste executado em {ref}")
    return out


def _file_ok(paths: Paths, relative: str) -> bool:
    try:
        path = paths.inside(relative)
        return path.is_file() and path.stat().st_size > 0
    except (OSError, ValueError):
        return False


def problems(paths: Paths, state: dict, criterion: dict, record: dict, level: str) -> list[str]:
    """What is missing for `level` (IMPLEMENTED, TESTED or VERIFIED)."""
    out = [] if record["implementation"] else ["nenhum arquivo de implementação"]
    out += [f"implementação inexistente: {f}" for f in record["implementation"] if not _file_ok(paths, f)]
    if level == "IMPLEMENTED":
        return out
    out += test_problems(state, record["tests"])
    if level == "TESTED":
        return out
    if not record["evidence"]:
        out.append("nenhuma evidência")
    out += [f"evidência inexistente: {e['path']}" for e in record["evidence"] if not _file_ok(paths, e["path"])]
    out += [f"evidência alterada depois do registro: {e['path']}" for e in record["evidence"]
            if _file_ok(paths, e["path"]) and file_sha(paths.inside(e["path"])) != e["sha256"]]
    if criterion["needsPhysicalDevice"] and not any(e["kind"] == "physical" for e in record["evidence"]):
        out.append("exige evidência de aparelho físico (kind=physical)")
    if not record["verifiedBy"]:
        out.append("sem verificador")
    elif record["verifiedBy"] in record["implementedBy"]:
        out.append("o executor não verifica o próprio trabalho")
    return out


def blank(criterion_id: str, component: str, pillar: str) -> dict:
    return {"id": criterion_id, "component": component, "pillar": pillar, "state": "NOT_STARTED", "implementation": [], "tests": [], "result": None,
            "commit": None, "evidence": [], "limitations": [], "implementedBy": [], "verifiedBy": None}


def executors(state: dict, pillar: str, scope: str | None = None) -> set[str]:
    """Agents who produced work in a pillar, one component ('PE-001') or one task ('T-0001')."""
    out = set()
    for task in state["tasks"].values():
        if task["pillar"] == pillar and task["role"] == "executor" and scope in (None, task["component"], task["id"]):
            out.add(task["agent"])
    for record in state["requirements"].values():
        if record["pillar"] == pillar and scope in (None, record["component"]):
            out |= set(record["implementedBy"])
    return out


def source_sha(paths: Paths, pillar: str) -> str:
    """Fingerprint of the delivered sources; an audit only covers the code it saw."""
    files = sorted(f for d in SOURCES.get(pillar, ()) for f in (paths.root / d).rglob("*") if f.is_file())
    return sha("\n".join(f"{f.relative_to(paths.root).as_posix()} {file_sha(f)}" for f in files))


def pillar_audit(paths: Paths, state: dict, pillar: str) -> tuple[dict | None, str | None]:
    """Latest pillar-wide audit and why it does not count, if it does not."""
    found = [a for a in state["audits"] if a["pillar"] == pillar and a["scope"] == "pillar"]
    if not found:
        return None, "auditoria independente do pilar não registrada"
    audit = found[-1]
    if audit["verdict"] != "APPROVED":
        return audit, "a última auditoria do pilar não aprovou"
    if audit["auditor"] in executors(state, pillar):
        return audit, "o auditor do pilar também executou trabalho nele"
    changed = max((r["seq"] for r in state["requirements"].values()
                   if r["pillar"] == pillar and r["component"] != "PG"), default=0)
    if changed > audit["seq"]:
        return audit, "requisitos mudaram depois da auditoria: é preciso auditar de novo"
    if audit.get("sourceSha256") != source_sha(paths, pillar):
        return audit, "o código mudou depois da auditoria: é preciso auditar de novo"
    return audit, None


def docs_problems(paths: Paths, state: dict, document: dict, pillar: str) -> list[str]:
    expected = document["requiredDocsCount"]
    declared = state["pillars"][pillar]["requiredDocs"]
    out = []
    if len(declared) < expected:
        out.append(f"documentos obrigatórios declarados: {len(declared)} de {expected}")
    out += [f"documento ausente ou vazio: {d}" for d in declared if not _file_ok(paths, d)]
    if not _file_ok(paths, paths.relative(str(paths.pillar(pillar) / "README.md"))):
        out.append("README.md do pilar ausente")
    return out


def view(paths: Paths, state: dict, pillar: str) -> list[dict]:
    """Criteria merged with their registry record. `valid` tells if VERIFIED still holds today."""
    document = load_requirements(paths, pillar)
    if not document:
        return []
    out = []
    for c in criteria(document):
        record = dict(blank(c["id"], c["component"], pillar), **state["requirements"].get(c["id"], {}))
        if c.get("derivedFrom"):
            missing = (docs_problems(paths, state, document, pillar) if c["derivedFrom"] == "documents"
                       else [p for p in [pillar_audit(paths, state, pillar)[1]] if p])
            record["state"] = "NOT_STARTED" if missing else "VERIFIED"
        elif record["state"] in IMPLEMENTED:
            missing = problems(paths, state, c, record, record["state"])
        else:
            missing = []
        out.append(dict(c, **{k: v for k, v in record.items() if k != "id"},
                        invalid=missing if record["state"] in IMPLEMENTED else [], missing=missing))
    return out


def percent(part: int, total: int) -> float:
    return round(100 * part / total, 1) if total else 0.0


def summarize(items: list[dict]) -> dict:
    """Implementation and homologation are different numbers and are never merged."""
    mandatory = [i for i in items if i["mandatory"]]
    implemented = [i for i in mandatory if i["state"] in IMPLEMENTED and not (i["state"] != "VERIFIED" and i["invalid"])]
    verified = [i for i in mandatory if i["state"] == "VERIFIED" and not i["invalid"]]
    return {"total": len(items), "mandatory": len(mandatory), "implemented": len(implemented),
            "verified": len(verified), "implementationPercent": percent(len(implemented), len(mandatory)),
            "homologationPercent": percent(len(verified), len(mandatory)),
            "states": {s: sum(i["state"] == s for i in items) for s in STATES},
            "invalidated": [i["id"] for i in items if i["invalid"]]}


def rollup(items: list[dict]) -> str:
    states = {i["state"] for i in items if i["mandatory"]} or {"NOT_STARTED"}
    for s in ("FAILED", "BLOCKED"):
        if s in states:
            return s
    if len(states) == 1:
        return states.pop()
    if states <= set(IMPLEMENTED):
        return next(s for s in IMPLEMENTED if s in states)
    return "IN_PROGRESS"


def apply_requirement(paths: Paths, state: dict, criterion: dict, change: dict, agent: str, pillar: str) -> dict:
    """New record for one criterion, or RegistryError when a rule refuses it."""
    rid = criterion["id"]
    if criterion.get("derivedFrom"):
        raise RegistryError(f"{rid}: estado calculado automaticamente ({criterion['derivedFrom']}), não pode ser gravado")
    record = dict(blank(rid, criterion["component"], pillar), **{k: v for k, v in state["requirements"].get(rid, {}).items()
                                 if k not in ("seq", "updatedAt")})
    unknown = set(change) - {"id", "state", "implementation", "tests", "result", "commit", "evidence", "limitations",
                             "replace"}
    if unknown:
        raise RegistryError(f"{rid}: campos desconhecidos {sorted(unknown)}")
    for key in ("implementation", "tests", "limitations"):
        if key in change:
            values = [paths.relative(v) for v in change[key]] if key == "implementation" else change[key]
            record[key] = list(dict.fromkeys(values if change.get("replace") else [*record[key], *values]))
    if "evidence" in change:
        fresh = [evidence(paths, e, rid) for e in change["evidence"]]
        old = [] if change.get("replace") else [e for e in record["evidence"] if e["path"] not in {f["path"] for f in fresh}]
        record["evidence"] = old + fresh
    for key in ("result", "commit"):
        if change.get(key):
            record[key] = change[key]
    target = change.get("state", record["state"])
    if target not in STATES:
        raise RegistryError(f"{rid}: estado inválido {target}")
    touched = "implementation" in change or (target in ("IN_PROGRESS", "IMPLEMENTED") and target != record["state"])
    if touched and agent not in record["implementedBy"]:
        record["implementedBy"] = [*record["implementedBy"], agent]
    if target == "VERIFIED":
        record["verifiedBy"] = agent
        if not record["implementedBy"]:
            raise RegistryError(f"{rid}: sem executor registrado; marque IMPLEMENTED com o agente executor primeiro")
    else:
        record["verifiedBy"] = None
    record["state"] = target
    if target in IMPLEMENTED:
        missing = problems(paths, state, criterion, record, target)
        if missing:
            raise RegistryError(f"{rid}: {target} recusado: " + "; ".join(missing))
    if target in ("BLOCKED", "FAILED") and not (change.get("result") or change.get("limitations")):
        raise RegistryError(f"{rid}: {target} exige --result ou --limitation com o motivo")
    return record


def declared(data, key: str) -> list:
    """Every value of `key` anywhere in an evidence file."""
    if isinstance(data, list):
        return [v for item in data for v in declared(item, key)]
    if not isinstance(data, dict):
        return []
    return [v for k, v in data.items() if k == key] + [v for item in data.values() for v in declared(item, key)]


def environments(data) -> set[str]:
    """Every measurement environment declared anywhere in an evidence file."""
    if isinstance(data, list):
        return set().union(*map(environments, data)) if data else set()
    if not isinstance(data, dict):
        return set()
    own = {str(v) for k, v in data.items() if k == "environment"}
    if data.get("isEmulator"):
        own.add("EMULATOR")
    return own.union(*map(environments, data.values()))


def evidence(paths: Paths, item: dict, criterion: str | None = None) -> dict:
    kind, relative = item["kind"], paths.relative(item["path"])
    if kind not in KINDS:
        raise RegistryError(f"Tipo de evidência inválido: {kind} (use {', '.join(KINDS)})")
    if not _file_ok(paths, relative):
        raise RegistryError(f"Evidência inexistente ou vazia: {relative}")
    device = item.get("device")
    if kind == "physical":
        if not device:
            raise RegistryError("Evidência physical exige o aparelho (--device \"modelo / fingerprint\")")
        if relative.endswith(".json"):
            try:
                data = json.loads(paths.inside(relative).read_text("utf-8"))
            except ValueError as error:
                raise RegistryError(f"Evidência physical com JSON inválido: {relative}") from error
            found = environments(data)
            if found - {"PHYSICAL_DEVICE"}:
                raise RegistryError(f"{relative} foi gerado em emulador ou host e não é evidência physical")
            if not found:
                raise RegistryError(f"{relative} não declara environment=PHYSICAL_DEVICE")
            poco = declared(data, "isPoco")
            if not poco or not all(v is True for v in poco):
                raise RegistryError(f"{relative} {'não é um POCO' if poco else 'não declara isPoco'}")
            results = data.get("criteria") if isinstance(data, dict) else None
            # MEASURED: o critério não fixa um número e quem verifica decide.
            if criterion and isinstance(results, dict) and results.get(criterion) not in ("PASS", "MEASURED"):
                raise RegistryError(f"{relative} traz {criterion} como {results.get(criterion, 'ausente')}")
        else:
            raise RegistryError("Evidência physical deve ser o JSON gerado pelo aplicativo de diagnóstico")
    return {"path": relative, "kind": kind, "sha256": file_sha(paths.inside(relative)), "device": device}
