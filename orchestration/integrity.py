"""Whole-registry validation: schemas, event chain, derived files and locked criteria."""
from __future__ import annotations

import json

from . import rules, schema
from .paths import SLUGS, Paths
from .store import Store, file_sha, replay


def validate_all(paths: Paths, state: dict | None = None) -> list[str]:
    store = Store(paths)
    events, problem, _ = store.read_events()
    errors = [f"events.jsonl: {problem}"] if problem else []
    if not events:
        return [*errors, "registro vazio: rode 'python3 -m orchestration init'"]
    for event in events:
        errors += [f"evento {event['seq']}: {e}" for e in schema.validate(event, "event", paths.schemas)]
    on_disk = store._read_state(paths.state)
    if on_disk is None:
        errors.append("state.json ausente, inválido ou editado à mão")
    elif not problem and on_disk != replay(events):
        errors.append("state.json não corresponde ao log de eventos")
    state = state or on_disk or replay(events)
    errors += rules.criteria_errors(paths, state)
    for number in SLUGS:
        errors += pillar_errors(paths, state, number)
    lock = paths.registry / "ai-labs.lock.json"
    if lock.exists():
        data = json.loads(lock.read_text("utf-8"))
        found = schema.validate(data, "ai-labs-lock", paths.schemas)
        errors += [f"ai-labs.lock.json {e}" for e in found]
        for item in [] if found else data["agents"] + data["skills"]:
            path = paths.inside(item["path"])
            if not path.is_file() or file_sha(path) != item["sha256"]:
                errors.append(f"{item['path']} difere de ai-labs.lock.json")
    return errors


def pillar_errors(paths: Paths, state: dict, number: str) -> list[str]:
    path, errors = paths.pillar(number) / "pillar.json", []
    try:
        data = json.loads(path.read_text("utf-8"))
    except (OSError, ValueError):
        return [f"Pilar {number}: pillar.json ausente ou inválido"]
    errors += [f"Pilar {number}: {e}" for e in schema.validate(data, "pillar", paths.schemas)]
    info = state["pillars"][number]
    for field in ("status", "approval", "history"):
        if data.get(field) != info[field]:
            errors.append(f"Pilar {number}: campo '{field}' de pillar.json difere do registro")
    if not (paths.pillar(number) / "README.md").is_file():
        errors.append(f"Pilar {number}: README.md ausente")
    if not paths.requirements(number).exists():
        return errors
    try:
        document = rules.load_requirements(paths, number)
    except ValueError:
        return [*errors, f"Pilar {number}: requirements.json inválido"]
    found = schema.validate(document, "requirements", paths.schemas)
    if found:
        return [*errors, *(f"Pilar {number}: {e}" for e in found)]
    items = rules.criteria(document)
    if len({c["id"] for c in items}) != len(items):
        errors.append(f"Pilar {number}: ids de requisito repetidos")
    for merged in rules.view(paths, state, number):
        if merged.get("derivedFrom"):  # computed from files on every read, never recorded
            continue
        written = next(c for c in items if c["id"] == merged["id"])
        if any(written[k] != merged[k] for k in rules.DYNAMIC):
            errors.append(f"{merged['id']}: requirements.json difere do registro (use req-set)")
    return errors
