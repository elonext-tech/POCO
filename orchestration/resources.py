"""Resource controller: agent leases, duplicate tasks and a hash cache for unchanged files.

Tokens and GitHub Actions minutes are stored only when someone supplies them. The controller
measures nothing about them and reports None ('indisponível') otherwise.
"""
from __future__ import annotations

import json
import re
import time
import unicodedata

from .paths import Paths
from .store import RegistryError, atomic_write, dump, file_sha, git, sha

MAX_AGENTS = 4
LEASE_SECONDS = 4 * 3600
METRICS = ("tokensIn", "tokensOut", "actionsMinutes")


def leases(paths: Paths) -> dict[str, dict]:
    """Live leases by task; expired or unreadable files are dropped."""
    live = {}
    for path in sorted(paths.leases.glob("T-*.json")):
        try:
            data = json.loads(path.read_text("utf-8"))
            if data["expires"] > time.time():
                live[data["task"]] = data
                continue
        except (OSError, ValueError, KeyError):
            pass
        path.unlink(missing_ok=True)
    return live


def acquire(paths: Paths, task: str, agent: str) -> bool:
    """Caller holds the registry lock. Renewing a lease never needs a free slot."""
    live = leases(paths)
    if task not in live and len(live) >= MAX_AGENTS:
        return False
    atomic_write(paths.leases / f"{task}.json", dump({"task": task, "agent": agent,
                                                      "expires": time.time() + LEASE_SECONDS}))
    return True


def release(paths: Paths, task: str) -> None:
    (paths.leases / f"{task}.json").unlink(missing_ok=True)


def normalized(title: str) -> str:
    text = unicodedata.normalize("NFKD", title.lower()).encode("ascii", "ignore").decode()
    return " ".join(re.findall(r"\w+", text))


def duplicate(state: dict, pillar: str, title: str, requirement: str | None, role: str) -> str | None:
    """Open task with the same title, or the same requirement and role."""
    for task in state["tasks"].values():
        if task["state"] in ("IN_PROGRESS", "WAITING") and task["pillar"] == pillar:
            if normalized(task["title"]) == normalized(title) or (
                    requirement and task["requirement"] == requirement and task["role"] == role):
                return task["id"]
    return None


def fingerprint(paths: Paths, targets: list[str]) -> str:
    """Content hash of tracked and untracked, non-ignored files under the targets."""
    listed = git(paths.root, "ls-files", "-co", "--exclude-standard", "--", *targets)
    if listed is not None:
        names = listed.splitlines()
    else:
        names = [f.relative_to(paths.root).as_posix() for t in targets
                 for f in ([paths.inside(t)] if paths.inside(t).is_file() else paths.inside(t).rglob("*")) if f.is_file()]
    if not names:
        raise RegistryError(f"Nenhum arquivo em {', '.join(targets)}")
    parts = [f"{n}\0{file_sha(paths.root / n)}" for n in sorted(set(names)) if (paths.root / n).is_file()]
    return sha("\n".join(parts))


def _cache(paths: Paths) -> dict:
    try:
        data = json.loads(paths.cache.read_text("utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def unchanged(paths: Paths, key: str, targets: list[str]) -> bool:
    return _cache(paths).get(key) == fingerprint(paths, targets)


def mark(paths: Paths, key: str, targets: list[str]) -> None:
    atomic_write(paths.cache, dump(dict(_cache(paths), **{key: fingerprint(paths, targets)})))


def metrics(state: dict) -> dict:
    out = {}
    for key in METRICS:
        values = [t["metrics"][key] for t in state["tasks"].values() if t["metrics"][key] is not None]
        out[key] = sum(values) if values else None
    out["reportedBy"] = sum(any(t["metrics"][k] is not None for k in METRICS) for t in state["tasks"].values())
    return out
