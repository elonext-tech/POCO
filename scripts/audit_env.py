#!/usr/bin/env python3
"""Audita as ferramentas desta máquina e grava reports/environment.json e docs/ENVIRONMENT.md.

Cada valor vem de um comando ou arquivo lido agora. A lista de servidores MCP é a exceção: ela
foi observada na sessão do Claude Code e tem a data da observação.
"""
from __future__ import annotations

import datetime as dt
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SDK = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "/opt/android-sdk")
NDK = "28.2.13676358"
MCP_OBSERVED = "2026-12-23"
MCP = [{"name": n, "status": "conectado"} for n in ("Serena", "Context7", "Playwright", "claude-artifacts")] + [
    {"name": "plugin product-management (todos os servidores)", "status": "falhou",
     "detail": "o proxy da sessão recusou o host (403)"}]


def run(*command: str) -> str | None:
    try:
        out = subprocess.run(command, capture_output=True, text=True, timeout=60)
    except (OSError, subprocess.TimeoutExpired):
        return None
    lines = [x.strip() for x in (out.stdout + out.stderr).splitlines()]
    lines = [x for x in lines if x and not re.match(r"Picked up _?JAVA|-+$|Welcome to Gradle|NOTE:", x)]
    return "\n".join(lines) if out.returncode == 0 else None


def tool(name: str, path: str | Path | None, *args: str, pattern: str = r"\d+(?:\.\d+)+[\w.+-]*", note: str | None = None) -> dict:
    found = str(path) if path and Path(path).exists() else None
    text = run(found, *args) if found and args else None
    match = re.search(pattern, text) if text else None
    return {"name": name, "available": bool(found), "version": match.group(0) if match else None, "path": found, "note": note}


def properties(folder: Path) -> str | None:
    try:
        match = re.search(r"Pkg\.Revision\s*=\s*(\S+)", (folder / "source.properties").read_text("utf-8"))
    except OSError:
        return None
    return match.group(1) if match else None


def kotlin() -> dict:
    """Kotlin comes from the Gradle plugin; the version is read from the build files."""
    for path in (ROOT / "gradle" / "libs.versions.toml", ROOT / "build.gradle.kts"):
        if path.exists():
            text = path.read_text("utf-8")
            match = re.search(r"^kotlin\s*=\s*\"([^\"]+)\"", text, re.M) or re.search(r"kotlin[^\n]*version\s*\"([^\"]+)\"", text)
            if match:
                return {"name": "Kotlin", "available": True, "version": match.group(1), "path": path.relative_to(ROOT).as_posix(),
                        "note": "plugin do Gradle; versão declarada, sem kotlinc instalado"}
    return {"name": "Kotlin", "available": False, "version": None, "path": None, "note": "versão não encontrada no build"}


def folders(path: Path) -> list[str]:
    return sorted(p.name for p in path.iterdir() if p.is_dir()) if path.is_dir() else []


def wrapper() -> str | None:
    try:
        match = re.search(r"gradle-([\d.]+)-", (ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text("utf-8"))
    except OSError:
        return None
    return match.group(1) if match else None


def plugins() -> list[dict]:
    text = run("claude", "plugin", "list", "--json") if shutil.which("claude") else None
    try:
        return [{"name": p.get("id") or p.get("name"), "version": None if p.get("version") == "unknown" else p.get("version"), "enabled": p.get("enabled")}
                for p in json.loads(text)] if text else []
    except (ValueError, AttributeError, TypeError):
        return []


def collect() -> dict:
    which = shutil.which
    ndk = SDK / "ndk" / NDK
    sdk_cmake = sorted((SDK / "cmake").glob("*/bin/cmake"))
    java = which("java")
    tools = [
        tool("Claude Code", which("claude"), "--version"),
        tool("gh", which("gh"), "--version"),
        tool("Python", sys.executable, "--version"),
        tool("Java", java, "-version"),
        tool("Gradle", which("gradle"), "--version", note=f"o projeto usa o wrapper {wrapper()}" if wrapper() else None),
        kotlin(),
        tool("CMake do SDK", sdk_cmake[-1] if sdk_cmake else None, "--version"),
        tool("CMake do sistema", which("cmake"), "--version"),
        {"name": "Android SDK", "available": SDK.is_dir(), "version": None, "path": str(SDK) if SDK.is_dir() else None,
         "note": f"platforms: {', '.join(folders(SDK / 'platforms')) or 'nenhuma'}; "
                 f"build-tools: {', '.join(folders(SDK / 'build-tools')) or 'nenhuma'}"},
        {"name": "Android NDK", "available": ndk.is_dir(), "version": properties(ndk), "path": str(ndk) if ndk.is_dir() else None, "note": None},
        tool("adb", which("adb") or SDK / "platform-tools" / "adb", "version", pattern=r"\d+\.\d+\.\d+(?:-\d+)?(?=\n|$)"),
        tool("trace_processor (Perfetto)", which("trace_processor") or which("trace_processor_shell"), "--version",
             note="sem ele não há análise local de traces"),
        tool("qemu-aarch64-static", which("qemu-aarch64-static"), "--version",
             note="executa binários arm64 no host; não mede desempenho de POCO"),
        tool("Node.js", which("node"), "--version", note="usado para conferir o painel com Playwright"),
    ]
    adb = next(t for t in tools if t["name"] == "adb")["path"]
    listed = run(adb, "devices") if adb else None
    devices = [x.split()[0] for x in (listed or "").splitlines() if re.fullmatch(r"\S+\s+(device|unauthorized|offline)", x)]
    claude = ROOT / ".claude"
    return {
        "schemaVersion": 1, "generatedAt": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "tools": tools,
        "devices": {"kvm": Path("/dev/kvm").exists(), "adbEmulators": sum(x.startswith("emulator-") for x in devices),
                    "adbPhysical": sum(not x.startswith("emulator-") for x in devices),
                    "emulatorPackage": (SDK / "emulator").is_dir(),
                    "note": "Licenças do SDK aceitas pelo sdkmanager na instalação desta sessão"},
        "mcpServers": {"observedAt": MCP_OBSERVED, "servers": MCP},
        "plugins": plugins(),
        "projectAgents": sorted(p.stem for p in (claude / "agents").glob("*.md")),
        "projectSkills": sorted(p.parent.name for p in (claude / "skills").glob("*/SKILL.md")),
    }


def markdown(d: dict) -> str:
    rows = "\n".join(f"| {t['name']} | {'sim' if t['available'] else 'não'} | {t['version'] or '—'} | "
                     f"{'`' + t['path'] + '`' if t['path'] else '—'} | {t['note'] or ''} |" for t in d["tools"])
    servers = "\n".join(f"- {s['name']}: {s['status']}{' (' + s['detail'] + ')' if s.get('detail') else ''}"
                        for s in d["mcpServers"]["servers"])
    known = [f"{p['name'].split('@')[0]} {p['version']}" for p in d["plugins"] if p["version"]]
    plugs = (f"{len(d['plugins'])}; com versão informada: {', '.join(known)}; os demais não informam versão"
             if d["plugins"] else "lista não obtida")
    dev = d["devices"]
    missing = [t["name"] for t in d["tools"] if not t["available"]]
    return f"""# Ambiente

Gerado por `python3 scripts/audit_env.py` em {d['generatedAt']}. Dados completos em `reports/environment.json`. Descreve a máquina em que o script rodou; rode de novo em outra sessão.

| Ferramenta | Disponível | Versão | Caminho | Observação |
|---|---|---|---|---|
{rows}

## Aparelhos

- KVM: {'sim' if dev['kvm'] else 'não; o emulador não tem aceleração de hardware'}.
- No adb: {dev['adbPhysical']} aparelho(s) físico(s) e {dev['adbEmulators']} emulador(es).
- Requisitos marcados com `needsPhysicalDevice` só podem ser homologados com um POCO físico.
- {dev['note']}.

## Servidores MCP (observados em {d['mcpServers']['observedAt']})

{servers}

## Claude Code

- Plugins instalados: {plugs}.
- Agentes do projeto ({len(d['projectAgents'])}): {', '.join(d['projectAgents'])}.
- Skills do projeto ({len(d['projectSkills'])}): {', '.join(d['projectSkills'])}.

## Indisponível

{chr(10).join('- ' + m for m in missing) or '- Nada nesta lista.'}
"""


if __name__ == "__main__":
    data = collect()
    for path, text in ((ROOT / "reports" / "environment.json", json.dumps(data, ensure_ascii=False, indent=1) + "\n"),
                       (ROOT / "docs" / "ENVIRONMENT.md", markdown(data))):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, "utf-8")
    print("reports/environment.json, docs/ENVIRONMENT.md")
