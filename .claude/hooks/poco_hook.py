#!/usr/bin/env python3
"""Hooks do Claude Code: session-start, post-edit, pre-tool e stop.

Erro interno nunca bloqueia a sessão (sai com 0). Nada aqui publica, assina ou apaga arquivos do projeto.
"""
import json
import os
import re
import sys
import time
from pathlib import Path

ROOT = Path(os.environ.get("POCO_ORCH_ROOT") or Path(__file__).resolve().parents[2]).resolve()
CODE = Path(__file__).resolve().parents[2]
# Only the CLI writes these files.
PROTECTED = re.compile(r"^(registry/(criteria\.lock|state)\.json|registry/events\.jsonl|registry/snapshots/.*"
                       r"|pillars/[^/]+/requirements\.json)$")
PILLAR = re.compile(r"^pillars/[^/]+/pillar\.json$")
NAMES = r"\S*(?:criteria\.lock\.json|registry/state\.json|events\.jsonl)"
SHELL_WRITE = re.compile(rf">\s*[\"']?{NAMES}|\b(?:tee|rm|truncate|sed\s+-\S*i)\b[^|;&\n]*{NAMES}"
                         rf"|\b(?:mv|cp)\b[^|;&\n]*\s{NAMES}[\"']?\s*(?:$|[|;&\n])")
APPROVE = re.compile(r"-m\s+orchestration\s+owner-approve\b")
MAX_LOG = 1_000_000


def relative(value):
    try:
        return Path(os.path.abspath(value)).resolve().relative_to(ROOT).as_posix()
    except (ValueError, TypeError):
        return None


def decide(decision, reason):
    print(json.dumps({"hookSpecificOutput": {"hookEventName": "PreToolUse", "permissionDecision": decision,
                                             "permissionDecisionReason": reason}}, ensure_ascii=False))


def approval_changed(path, data):
    """Apply the edit in memory and compare the fields that only the registry may change."""
    before = path.read_text("utf-8")
    if "content" in data:
        after = data["content"]
    else:
        after = before.replace(data["old_string"], data["new_string"], -1 if data.get("replace_all") else 1)
    old = json.loads(before)
    try:
        new = json.loads(after)
    except ValueError:
        return True
    return any(new.get(k) != old.get(k) for k in ("approval", "status", "history"))


def pre_tool(event):
    data = event.get("tool_input") or {}
    if event.get("tool_name") == "Bash":
        command = data.get("command", "")
        if SHELL_WRITE.search(command):
            decide("deny", "Critérios e registro só mudam pelo CLI python3 -m orchestration.")
        elif APPROVE.search(command):
            decide("ask", "Este comando registra a aprovação do proprietário. Confirme só se ela é sua.")
        return
    name = relative(data.get("file_path"))
    if not name:
        return
    if PROTECTED.match(name):
        decide("deny", f"{name} só muda pelo CLI: python3 -m orchestration (req-set, audit-record, checkpoint).")
    elif PILLAR.match(name) and (ROOT / name).exists() and approval_changed(ROOT / name, data):
        decide("deny", "approval, status e history do pilar só mudam pelo gate e por owner-approve.")


def post_edit(event):
    name = relative((event.get("tool_input") or {}).get("file_path"))
    if not name or name.startswith((".git/", "registry/")):
        return
    log = ROOT / "registry" / "local" / "changes.jsonl"
    log.parent.mkdir(parents=True, exist_ok=True)
    if log.exists() and log.stat().st_size > MAX_LOG:
        log.replace(log.with_suffix(".old"))
    row = {"at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), "file": name, "agent": event.get("agent_type")}
    with open(log, "a", encoding="utf-8") as f:
        f.write(json.dumps(row, ensure_ascii=False) + "\n")


def registry():
    sys.path.insert(0, str(CODE))
    from orchestration.paths import Paths
    from orchestration.store import Store
    paths = Paths(ROOT)
    return paths, Store(paths)


def session_start(event):
    paths, store = registry()
    from orchestration.handoff import short
    print(json.dumps({"hookSpecificOutput": {"hookEventName": "SessionStart",
                                             "additionalContext": short(paths, store.load())}}, ensure_ascii=False))


def stop(event):
    """Local checkpoint, and derived files only when they are behind the registry."""
    paths, store = registry()
    seq = store.load()["seq"]
    if not seq:
        return
    if not any(p.name.startswith(f"{seq:06d}-") for p in store.snapshots()):
        store.checkpoint()
    from orchestration.dashboard import read_built
    built = read_built(paths)
    if not built or built["seq"] != seq:
        from orchestration.sync import sync
        with store.locked():
            sync(paths, store.load())


HANDLERS = {"session-start": session_start, "post-edit": post_edit, "pre-tool": pre_tool, "stop": stop}

if __name__ == "__main__":
    try:
        HANDLERS[sys.argv[1]](json.load(sys.stdin))
    except Exception as error:  # a broken hook must not stop the session
        print(f"poco_hook: {type(error).__name__}: {error}", file=sys.stderr)
    sys.exit(0)
