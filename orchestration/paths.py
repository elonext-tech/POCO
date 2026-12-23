"""Repository paths and the fixed pillar list."""
from __future__ import annotations

import os
from pathlib import Path

PILLARS = tuple(tuple(x.split("-", 1)) for x in (
    "01-poco-engine", "02-neural-engine", "03-instant-response", "04-thermal-control", "05-smart-ram",
    "06-battery-intelligence", "07-voice-engine", "08-always-listening", "09-vision-engine",
    "10-screen-intelligence", "11-universal-control", "12-knowledge-central", "13-reasoning-engine",
    "14-fact-checker", "15-personal-memory", "16-predictive-assistant", "17-agent-orchestrator",
    "18-self-recovery", "19-smart-updates", "20-privacy-shield"))
SLUGS = {number: f"{number}-{slug}" for number, slug in PILLARS}


def pillar_title(number: str) -> str:
    words = SLUGS[number][3:].split("-")
    return " ".join({"poco": "POCO", "ram": "RAM"}.get(w, w.capitalize()) for w in words)


class Paths:
    def __init__(self, root: str | os.PathLike | None = None):
        self.root = Path(root or os.environ.get("POCO_ORCH_ROOT") or Path(__file__).resolve().parent.parent).resolve()
        self.registry = self.root / "registry"
        self.schemas = self.registry / "schemas"
        self.events = self.registry / "events.jsonl"
        self.state = self.registry / "state.json"
        self.criteria_lock = self.registry / "criteria.lock.json"
        self.snapshots = self.registry / "snapshots"
        self.local = self.registry / "local"          # runtime only, git-ignored
        self.lock = self.local / "registry.lock"
        self.leases = self.local / "leases"
        self.changes = self.local / "changes.jsonl"
        self.cache = self.local / "file-cache.json"
        self.handoff = self.root / "HANDOFF.md"
        self.dashboard = self.root / "dashboard"
        self.agent_names = self.registry / "agent-names.json"

    def pillar(self, number: str) -> Path:
        if number not in SLUGS:
            raise ValueError(f"Pilar desconhecido: {number}")
        return self.root / "pillars" / SLUGS[number]

    def requirements(self, number: str) -> Path:
        return self.pillar(number) / "requirements.json"

    def inside(self, relative: str) -> Path:
        """Resolve a repository file, refusing paths that leave the repository."""
        path = (self.root / relative).resolve()
        if path != self.root and self.root not in path.parents:
            raise ValueError(f"Caminho fora do repositório: {relative}")
        return path

    def relative(self, path: str) -> str:
        return self.inside(path).relative_to(self.root).as_posix()
