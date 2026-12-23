"""Append-only event log plus derived atomic state.

The log is the source of truth: every event carries a sequence number and the hash of the
previous one. state.json is the fold of the log and can always be rebuilt, from the newest
valid snapshot or from the first event. Writers hold one fcntl lock.
"""
from __future__ import annotations

import copy
import datetime as dt
import fcntl
import hashlib
import json
import os
import subprocess
import tempfile
from contextlib import contextmanager
from pathlib import Path

from . import schema
from .paths import SLUGS, Paths

SCHEMA_VERSION = 1
MAX_AUTO_SNAPSHOTS = 5
MAX_NAMED_SNAPSHOTS = 10
MAX_RUNS = 100


class RegistryError(Exception):
    """A rule or integrity check refused the operation."""


def now() -> str:
    return dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def canonical(value) -> str:
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def sha(text: str | bytes) -> str:
    return hashlib.sha256(text.encode() if isinstance(text, str) else text).hexdigest()


def file_sha(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def atomic_write(path: Path, text: str) -> None:
    """Readers see the old or the new file, never a partial one."""
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=path.parent, prefix=f".{path.name}.", suffix=".tmp")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write(text)
            f.flush()
            os.fsync(f.fileno())
        os.chmod(tmp, 0o644)
        os.replace(tmp, path)
    except BaseException:
        Path(tmp).unlink(missing_ok=True)
        raise
    fd = os.open(path.parent, os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def dump(value) -> str:
    return json.dumps(value, ensure_ascii=False, indent=1) + "\n"


def git(root: Path, *args: str) -> str | None:
    try:
        out = subprocess.run(["git", "-C", str(root), *args], capture_output=True, text=True, timeout=10)
    except (OSError, subprocess.TimeoutExpired):
        return None
    return out.stdout.strip() if out.returncode == 0 else None


def empty_state() -> dict:
    return {
        "schemaVersion": SCHEMA_VERSION, "seq": 0, "eventHash": "0" * 64, "updatedAt": None,
        "currentPillar": "01",
        "pillars": {n: {"status": "LOCKED", "approval": None, "criteriaSha256": None, "requiredDocs": [],
                        "history": []} for n in SLUGS},
        "requirements": {}, "tasks": {}, "suites": {}, "runs": [], "issues": {}, "audits": [], "note": None,
    }


def fold(state: dict, event: dict, prefix: list[dict]) -> dict:
    """Pure reducer. `prefix` holds the events before this one, used only by a restore."""
    kind, data, at = event["type"], event["data"], event["at"]
    if kind == "state.restored":
        state = replay(prefix[:data["toSeq"]])
    elif kind == "registry.init":
        state["currentPillar"] = data["currentPillar"]
        state["pillars"][data["currentPillar"]]["status"] = "IN_PROGRESS"
    elif kind == "criteria.locked":
        state["pillars"][data["pillar"]]["criteriaSha256"] = data["sha256"]
    elif kind == "task.saved":
        state["tasks"][data["id"]] = data
    elif kind == "requirement.set":
        for item in data["items"]:
            state["requirements"][item["id"]] = dict(item, seq=event["seq"], updatedAt=at)
    elif kind == "test.recorded":
        state["suites"][data["suite"]] = data
        state["runs"] = [*state["runs"], {k: v for k, v in data.items() if k != "cases"}][-MAX_RUNS:]
    elif kind == "issue.saved":
        state["issues"][data["id"]] = data
    elif kind == "audit.recorded":
        state["audits"].append(dict(data, seq=event["seq"]))
        if data["scope"] in state["tasks"]:
            state["tasks"][data["scope"]]["approval"] = data["verdict"]
    elif kind == "docs.declared":
        state["pillars"][data["pillar"]]["requiredDocs"] = data["paths"]
    elif kind == "owner.approved":
        state["pillars"][data["pillar"]]["approval"] = dict(data["approval"], seq=event["seq"])
    elif kind == "pillar.unlocked":
        state["pillars"][data["completed"]]["status"] = "APPROVED"
        state["pillars"][data["pillar"]]["status"] = "IN_PROGRESS"
        state["currentPillar"] = data["pillar"]
    elif kind == "pillar.anticipated":
        state["pillars"][data["pillar"]]["status"] = "ANTICIPATED"
    elif kind == "note.set":
        state["note"] = data["text"]
    elif kind != "files.changed":
        raise RegistryError(f"Tipo de evento desconhecido: {kind}")
    pillar = data.get("pillar") if isinstance(data, dict) else None
    if pillar in state["pillars"] and kind in ("criteria.locked", "docs.declared", "owner.approved",
                                               "pillar.unlocked", "pillar.anticipated", "audit.recorded"):
        state["pillars"][pillar]["history"].append({"seq": event["seq"], "at": at, "type": kind,
                                                    "actor": event["actor"]})
    state.update(seq=event["seq"], eventHash=event["hash"], updatedAt=at)
    return state


def replay(events: list[dict], base: dict | None = None) -> dict:
    state = copy.deepcopy(base) if base else empty_state()
    for event in events[state["seq"]:]:
        state = fold(state, copy.deepcopy(event), events)
    return state


def event_hash(event: dict) -> str:
    return sha(canonical({k: v for k, v in event.items() if k != "hash"}))


class Store:
    def __init__(self, paths: Paths | None = None):
        self.paths = paths or Paths()
        self.warnings: list[str] = []

    @contextmanager
    def locked(self):
        self.paths.local.mkdir(parents=True, exist_ok=True)
        with open(self.paths.lock, "a+") as f:
            fcntl.flock(f, fcntl.LOCK_EX)
            try:
                yield
            finally:
                fcntl.flock(f, fcntl.LOCK_UN)

    # -- reading ---------------------------------------------------------------

    def read_events(self) -> tuple[list[dict], str | None, int]:
        """Valid events, the problem found (None when intact) and the byte size of the valid part."""
        if not self.paths.events.exists():
            return [], None, 0
        events, previous, size = [], "0" * 64, 0
        raw = self.paths.events.read_bytes()
        for line in raw.splitlines(keepends=True):
            number = len(events) + 1
            torn = not line.endswith(b"\n")
            try:
                event = json.loads(line)
                good = event["seq"] == number and event["prev"] == previous and event["hash"] == event_hash(event)
            except (ValueError, KeyError, TypeError):
                good = False
            if torn:  # interrupted append: the event was never confirmed to its caller
                return events, "torn", size
            if not good:
                return events, f"evento {number} inválido ou adulterado", size
            events.append(event)
            previous, size = event["hash"], size + len(line)
        return events, None, size

    @staticmethod
    def _checksum(state: dict) -> str:
        return sha(canonical({k: v for k, v in state.items() if k != "checksum"}))

    def _read_state(self, path: Path) -> dict | None:
        try:
            state = json.loads(path.read_text("utf-8"))
            if state.pop("checksum") != self._checksum(state):
                return None
            return state if not schema.validate(state, "state", self.paths.schemas) else None
        except (OSError, ValueError, KeyError, AttributeError):
            return None

    def _matches(self, state: dict | None, events: list[dict]) -> bool:
        return bool(state and 0 < state["seq"] <= len(events)
                    and events[state["seq"] - 1]["hash"] == state["eventHash"])

    def _load(self) -> tuple[dict, list[dict], str | None, int]:
        events, problem, size = self.read_events()
        state = self._read_state(self.paths.state)
        if problem not in (None, "torn"):
            # Reading goes on from the last coherent state; every writer refuses.
            return state or replay(events), events, problem, size
        if self._matches(state, events):
            return (replay(events, state) if state["seq"] < len(events) else state), events, problem, size
        if events and self.paths.state.exists():
            self.warnings.append("state.json inválido: estado reconstruído dos eventos")
        for snapshot in self.snapshots():
            base = self._read_state(snapshot)
            if self._matches(base, events):
                return replay(events, base), events, problem, size
        return replay(events), events, problem, size

    def load(self) -> dict:
        return self._load()[0]

    # -- writing ---------------------------------------------------------------

    def mutate(self, build, actor: str) -> dict:
        """build(state) returns [(type, data), ...]; all of them are applied or none."""
        with self.locked():
            return self._mutate(build, actor)

    def _mutate(self, build, actor: str) -> dict:
        state, events, problem, size = self._load()
        if problem == "torn":
            self._drop_torn_tail(size)
        elif problem:
            raise RegistryError(f"events.jsonl corrompido ({problem}): recupere o arquivo do Git antes de gravar")
        pending = build(state)
        if not pending:
            return state
        added = []
        base_seq, previous = len(events), events[-1]["hash"] if events else "0" * 64
        for offset, (kind, data) in enumerate(pending, 1):
            event = {"seq": base_seq + offset, "at": now(), "actor": actor, "type": kind,
                     "data": json.loads(json.dumps(data)), "prev": previous}
            event["hash"] = previous = event_hash(event)
            errors = schema.validate(event, "event", self.paths.schemas)
            if errors:
                raise RegistryError("; ".join(errors[:5]))
            added.append(event)
        after = replay(events + added, state)
        errors = schema.validate(after, "state", self.paths.schemas)
        if errors:
            raise RegistryError("; ".join(errors[:5]))
        self.paths.events.parent.mkdir(parents=True, exist_ok=True)
        with open(self.paths.events, "ab") as f:
            f.write("".join(canonical(e) + "\n" for e in added).encode())
            f.flush()
            os.fsync(f.fileno())
        self.write_state(after)
        return after

    def _drop_torn_tail(self, size: int) -> None:
        raw = self.paths.events.read_bytes()
        keep = self.paths.local / f"torn-{now().replace(':', '')}.txt"
        keep.write_bytes(raw[size:])
        with open(self.paths.events, "r+b") as f:
            f.truncate(size)
            f.flush()
            os.fsync(f.fileno())
        self.warnings.append(f"Evento incompleto removido e guardado em {keep.name}")

    def write_state(self, state: dict, path: Path | None = None) -> None:
        body = {k: v for k, v in state.items() if k != "checksum"}
        atomic_write(path or self.paths.state, dump(dict(body, checksum=self._checksum(body))))

    # -- snapshots -------------------------------------------------------------

    def snapshots(self) -> list[Path]:
        """Newest first. Names start with the event number, so the name orders them."""
        return sorted(self.paths.snapshots.glob("*.json"), key=lambda p: p.name, reverse=True)

    def checkpoint(self, label: str | None = None) -> Path:
        """Manual checkpoints are kept in Git; hook checkpoints (auto) stay local."""
        with self.locked():
            state, _, problem, _ = self._load()
            if problem not in (None, "torn"):
                raise RegistryError(f"events.jsonl corrompido ({problem}): checkpoint recusado")
            name = f"{state['seq']:06d}-{label or 'auto'}.json"
            path = self.paths.snapshots / name
            if self._read_state(self.paths.state) != state:
                self.write_state(state)
            if not path.exists():
                self.write_state(state, path)
            auto = [p for p in self.snapshots() if p.name.endswith("-auto.json")]
            named = [p for p in self.snapshots() if not p.name.endswith("-auto.json")]
            for old in auto[MAX_AUTO_SNAPSHOTS:] + named[MAX_NAMED_SNAPSHOTS:]:
                old.unlink()
            return path

    def restore(self, name: str, actor: str) -> dict:
        """Return to a snapshot without deleting history: the restore is a new event."""
        found = [p for p in self.snapshots() if p.name == name or p.stem == name]
        if not found:
            raise RegistryError(f"Checkpoint não encontrado: {name}")
        snapshot = self._read_state(found[0])

        def build(state):
            events, _, _ = self.read_events()
            if not self._matches(snapshot, events):
                raise RegistryError("Checkpoint inválido ou de outro histórico")
            return [("state.restored", {"toSeq": snapshot["seq"], "snapshot": found[0].name})]
        return self.mutate(build, actor)
