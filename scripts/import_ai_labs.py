#!/usr/bin/env python3
"""Importa agentes, skills e o plano do pilar 01 de um clone local do AI-LABS (somente leitura, sem rede).

Uso: python3 scripts/import_ai_labs.py --source /caminho/ai-labs
Os agentes passam por central.export_agent; os nomes viram minúsculas com hífen, como o Claude Code exige.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
COMMIT = "866538119cea0be01727da868c830388873dd54c"
AGENTS = ("udp_architecture", "ai_solution_architect", "mobile_architect", "mobile_engineer", "software_engineer",
          "udp_performance", "udp_testing", "mobile_auditor", "quality_auditor", "udp_security",
          "delivery_coordinator", "udp_release")
LOCAL_AGENTS = ("poco_master", "progress_registrar", "resource_controller")
SKILLS = ("android-engineer", "mobile-performance", "mobile-testing", "mobile-privacy-permissions",
          "performance-engineering", "automated-testing", "regression-testing", "security-audit",
          "supply-chain-security", "software-architecture", "checkpoint-recovery", "token-optimization")
TASK = ("Implementar o POCO Engine em Android com Kotlin e C++ NDK: detectar aparelho, SoC, CPU, GPU, NPU, RAM e "
        "sistema, registrar capacidades, aplicar fallback seguro e medir desempenho com testes")
# Runs inside the clone, where 'orchestration' is the AI-LABS package and not ours.
PROBE = """
import json, sys
from orchestration.central import export_agent
from orchestration.mcp_server import plan_task
agents, task = json.loads(sys.stdin.read())
print(json.dumps({"agents": {a: export_agent(a, "claude") for a in agents}, "plan": plan_task(task)}, ensure_ascii=False))
"""
FOOTER = """
## Neste repositório (ELONEXT POCO CORE)

- Siga `CLAUDE.md`: só o pilar liberado, critérios travados, nenhum resultado inventado, teste pulado não é aprovado.
- Das skills citadas acima, use apenas as que existem em `.claude/skills/`. Não há servidor MCP do AI-LABS aqui.
- O registro de tarefa é `python3 -m orchestration task-start | task-update | task-finish`, com `--agent {name}`.
- Quem executa não audita nem verifica o próprio trabalho.
"""


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def front(text: str) -> dict[str, str]:
    """Top-level and metadata keys of a simple YAML front matter."""
    match = re.match(r"---\n(.*?)\n---\n", text, re.S)
    if not match:
        raise SystemExit("frontmatter ausente")
    rows = re.findall(r"^\s*([a-z][\w-]*):[ \t]*(.*)$", match.group(1), re.M)
    return {k: v.strip().strip('"') for k, v in rows}


def write(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--source", type=Path, required=True)
    source = ap.parse_args().source.resolve()
    git = ["git", "-C", str(source)]
    commit = subprocess.run([*git, "rev-parse", "HEAD"], capture_output=True, text=True, check=True).stdout.strip()
    dirty = subprocess.run([*git, "status", "--porcelain"], capture_output=True, text=True, check=True).stdout.strip()
    if commit != COMMIT or dirty:
        raise SystemExit(f"Clone inesperado: commit {commit}, alterações locais: {bool(dirty)}")
    probe = subprocess.run([sys.executable, "-c", PROBE], input=json.dumps([AGENTS, TASK]), cwd=source, text=True,
                           capture_output=True, check=True, env=dict(os.environ, PYTHONDONTWRITEBYTECODE="1"))
    result = json.loads(probe.stdout)

    agents = []
    for original in AGENTS:
        name, exported = original.replace("_", "-"), result["agents"][original]
        text = exported.replace(f"name: {original}\n", f"name: {name}\n", 1) + FOOTER.format(name=name)
        meta = front(text)
        if meta["name"] != name or not meta["description"] or not meta["tools"]:
            raise SystemExit(f"frontmatter inválido: {original}")
        path = ROOT / ".claude" / "agents" / f"{name}.md"
        write(path, text.encode())
        toml = source / "agents" / f"{original}.toml"
        agents.append({"name": name, "original": original, "path": path.relative_to(ROOT).as_posix(), "version": None,
                       "license": "MIT", "sourcePath": f"agents/{original}.toml", "sourceSha256": sha(toml.read_bytes()),
                       "sha256": sha(text.encode())})
    skills = []
    for name in SKILLS:
        data = (source / "skills" / name / "SKILL.md").read_bytes()
        meta = front(data.decode())
        if meta["name"] != name:
            raise SystemExit(f"skill com nome inesperado: {name}")
        path = ROOT / ".claude" / "skills" / name / "SKILL.md"
        write(path, data)
        skills.append({"name": name, "path": path.relative_to(ROOT).as_posix(), "version": meta["version"],
                       "license": meta["license"], "sourcePath": f"skills/{name}/SKILL.md", "sourceSha256": sha(data),
                       "sha256": sha(data)})
    # The MIT notice has to travel with the copies.
    write(ROOT / ".claude" / "skills" / "LICENSE-AI-LABS", (source / "LICENSE").read_bytes())

    lock_path = ROOT / "registry" / "ai-labs.lock.json"
    old = json.loads(lock_path.read_text("utf-8")) if lock_path.exists() else {}
    lock = {"schemaVersion": 1, "source": "elonext-tech/ai-labs", "commit": commit, "license": "MIT", "agents": agents,
            "skills": skills, "verification": old.get("verification", {})}
    write(lock_path, (json.dumps(lock, ensure_ascii=False, indent=1) + "\n").encode())
    names = {a: a.replace("_", "-") for a in (*LOCAL_AGENTS, *AGENTS)}
    write(ROOT / "registry" / "agent-names.json", (json.dumps(names, indent=1) + "\n").encode())
    plan = {"source": f"elonext-tech/ai-labs@{commit}", "function": "orchestration.mcp_server.plan_task", "query": TASK,
            "output": result["plan"]}
    write(ROOT / "pillars" / "01-poco-engine" / "ai-labs-plan.json",
          (json.dumps(plan, ensure_ascii=False, indent=1) + "\n").encode())
    print(f"{len(agents)} agentes, {len(skills)} skills, plano nível {result['plan']['level']}")


if __name__ == "__main__":
    main()
