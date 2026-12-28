#!/usr/bin/env python3
"""Gera SBOM (CycloneDX 1.6), relatório de licenças e verificação de vulnerabilidades conhecidas.

Entradas reais: gradle.lockfile de cada módulo, POMs resolvidos e a base OSV do ecossistema Maven.
Somente biblioteca padrão. Sai com código 1 se houver licença desconhecida ou vulnerabilidade
em componente distribuído (runtime).
"""
from __future__ import annotations

import datetime
import hashlib
import json
import re
import sys
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
REPOS = ("https://maven-central.storage-download.googleapis.com/maven2/", "https://dl.google.com/dl/android/maven2/")
OSV = "https://osv-vulnerabilities.storage.googleapis.com/Maven/all.zip"
CACHE = Path.home() / ".cache" / "poco-supply-chain"
# Cada pilar tem arquivos próprios: regravar os de outro invalidaria a evidência já homologada.
NEURAL = "--neural" in sys.argv[1:]
INSTANT = "--instant" in sys.argv[1:]
THERMAL = "--thermal" in sys.argv[1:]
MEMORY = "--memory" in sys.argv[1:]
BATTERY = "--battery" in sys.argv[1:]
VOICE = "--voice" in sys.argv[1:]
APP = "--app" in sys.argv[1:]
MODULES = ("neural-core", "neural", "neural-sample") if NEURAL else ("instant-core", "instant", "instant-sample") if INSTANT else ("thermal-core", "thermal") if THERMAL else ("memory-core", "memory") if MEMORY else ("battery-core", "battery") if BATTERY else \
          ("voice-core", "voice-onnx", "voice") if VOICE else ("app",) if APP else \
          ("core", "engine", "sample", "benchmark", "macrobenchmark")
OUT = ROOT / "reports/neural" if NEURAL else ROOT / "reports/instant" if INSTANT else ROOT / "reports/thermal" if THERMAL else ROOT / "reports/memory" if MEMORY else ROOT / "reports/battery" if BATTERY else ROOT / "reports/voice" if VOICE else ROOT / "reports/app" if APP else ROOT / "reports"
NOTICES = OUT / "THIRD_PARTY_LICENSES.md" if NEURAL or INSTANT or THERMAL or MEMORY or BATTERY or VOICE or APP else ROOT / "THIRD_PARTY_LICENSES.md"
RUNTIME = {("neural-core", "runtimeClasspath"), ("neural", "releaseRuntimeClasspath"), ("neural-sample", "cpuMinifiedRuntimeClasspath")} if NEURAL else \
          {("instant-core", "runtimeClasspath"), ("instant", "releaseRuntimeClasspath"), ("instant-sample", "withMinifiedRuntimeClasspath")} if INSTANT else \
          {("thermal-core", "runtimeClasspath"), ("thermal", "releaseRuntimeClasspath")} if THERMAL else \
          {("memory-core", "runtimeClasspath"), ("memory", "releaseRuntimeClasspath")} if MEMORY else \
          {("battery-core", "runtimeClasspath"), ("battery", "releaseRuntimeClasspath")} if BATTERY else \
          {("voice-core", "runtimeClasspath"), ("voice-onnx", "runtimeClasspath"), ("voice", "releaseRuntimeClasspath")} if VOICE else \
          {("app", "releaseRuntimeClasspath")} if APP else \
          {("core", "runtimeClasspath"), ("engine", "releaseRuntimeClasspath"), ("sample", "minifiedRuntimeClasspath")}
LICENSES = {
    "apache": "Apache-2.0", "mit": "MIT", "eclipse public license 1.0": "EPL-1.0", "eclipse public license - v 1.0": "EPL-1.0",
    "eclipse public license v2": "EPL-2.0", "eclipse public license, version 2": "EPL-2.0", "eclipse public license - v 2.0": "EPL-2.0",
    "bsd-3": "BSD-3-Clause", "bsd 3": "BSD-3-Clause", "new bsd": "BSD-3-Clause", "3-clause bsd": "BSD-3-Clause", "bsd-2": "BSD-2-Clause",
    "bsd license": "BSD-3-Clause", "unicode": "Unicode-3.0", "icu": "ICU", "mozilla public license": "MPL-2.0", "mpl 2.0": "MPL-2.0",
    "bouncy castle": "MIT", "public domain": "Public-Domain", "cddl": "CDDL-1.1", "android software development kit": "Android-SDK",
    "eclipse distribution license": "BSD-3-Clause", "edl 1.0": "BSD-3-Clause", "bsd style": "BSD-3-Clause", "universal permissive": "UPL-1.0", "epl-2.0": "EPL-2.0", "gnu lesser": "LGPL-2.1-or-later", "lgpl": "LGPL-2.1-or-later",
}
NATIVE = {
    "group": "com.google", "name": "cpu_features", "version": "0.9.0", "license": "Apache-2.0", "scopes": {"runtime"},
    "sha256": "bdb3484de8297c49b59955c3b22dba834401bc2df984ef5cfc17acbe69c5018e", "purl": "pkg:github/google/cpu_features@v0.9.0",
}

# Motores nativos do aplicativo: não vêm do Maven, então a versão e a licença são declaradas aqui (assistant/docs/MODEL_LICENSES.md).
APP_NATIVE = [
    {"group": group, "name": name, "version": version, "license": license, "scopes": {"runtime"}, "purl": f"pkg:github/{group}/{name}@{version}"}
    for group, name, version, license in (
        ("ggml-org", "llama.cpp", "b4db4ebf", "MIT"), ("k2-fsa", "sherpa-onnx", "v1.13.8", "Apache-2.0"),
        ("microsoft", "onnxruntime", "v1.28.2", "MIT"), ("espeak-ng", "espeak-ng", "sherpa-onnx-1.13.8", "GPL-3.0-or-later"),
        ("googlefonts", "manrope", "4.505", "OFL-1.1"), ("rsms", "inter", "4.001", "OFL-1.1"), ("IBM", "plex", "mono-2.3", "OFL-1.1"),
    )
] if APP else []


def fetch(url: str, cached: bool = True) -> bytes | None:
    path = CACHE / hashlib.sha256(url.encode()).hexdigest()
    if cached and path.exists():
        return path.read_bytes()
    try:
        with urllib.request.urlopen(url, timeout=120) as r:
            data = r.read()
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise
    CACHE.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return data


def locked() -> dict:
    found = {}
    for module in MODULES:
        lock = ROOT / module / "gradle.lockfile"
        for line in lock.read_text().splitlines():
            if line.startswith("#") or line.startswith("empty=") or "=" not in line:
                continue
            gav, configs = line.split("=", 1)
            group, name, version = gav.split(":")
            item = found.setdefault((group, name, version), {"group": group, "name": name, "version": version, "scopes": set()})
            for c in configs.split(","):
                item["scopes"].add("runtime" if (module, c) in RUNTIME else "development")
    locked = {(m, c) for m in MODULES for line in (ROOT / m / "gradle.lockfile").read_text().splitlines() if "=" in line and line[0] != "#"
              for c in line.split("=", 1)[1].split(",")}
    if missing := RUNTIME - locked:
        raise SystemExit(f"arquivo de trava sem a configuração de runtime: {sorted(missing)}; rode com --write-locks")
    return found


def pom(group: str, name: str, version: str):
    rel = f"{group.replace('.', '/')}/{name}/{version}/{name}-{version}.pom"
    for repo in REPOS:
        data = fetch(repo + rel)
        if data:
            return ET.fromstring(re.sub(rb'xmlns="[^"]+"', b"", data, count=1))
    return None


def license_of(group: str, name: str, version: str, depth: int = 0) -> str:
    root = pom(group, name, version)
    if root is None or depth > 6:
        return "DESCONHECIDA"
    names = [(x.findtext("name") or "") + " " + (x.findtext("url") or "") for x in root.findall("licenses/license")]
    ids = []
    for text in names:
        ids.append(next((v for k, v in LICENSES.items() if k in text.lower()), f"NÃO MAPEADA ({text.strip()})"))
    if ids:
        return " OR ".join(sorted(set(ids)))
    parent = root.find("parent")
    if parent is not None:
        return license_of(parent.findtext("groupId").strip(), parent.findtext("artifactId").strip(), parent.findtext("version").strip(), depth + 1)
    return "DESCONHECIDA"


def version_key(v: str):
    """Ordenação de versões Maven suficiente para comparar limites da OSV."""
    out = []
    for part in re.findall(r"\d+|[a-z]+", v.lower()):
        rank = {"alpha": -5, "a": -5, "beta": -4, "b": -4, "milestone": -3, "m": -3, "rc": -2, "cr": -2, "snapshot": -1}
        out.append((1, int(part)) if part.isdigit() else (0, rank.get(part, 1)))
    while out and out[-1] == (1, 0):
        out.pop()
    return out + [(0, 0)]


def affected(version: str, entry: dict) -> bool:
    if version in entry.get("versions", []):
        return True
    for r in entry.get("ranges", []):
        if r.get("type") != "ECOSYSTEM":
            continue
        inside = False
        for e in r["events"]:
            if "introduced" in e:
                inside = inside or e["introduced"] == "0" or version_key(version) >= version_key(e["introduced"])
            elif "fixed" in e and version_key(version) >= version_key(e["fixed"]):
                inside = False
            elif "last_affected" in e and version_key(version) > version_key(e["last_affected"]):
                inside = False
        if inside:
            return True
    return False


def vulnerabilities(items: dict):
    archive = CACHE / "osv-maven.zip"
    data = fetch(OSV, cached=False)  # avisos novos saem todos os dias
    archive.write_bytes(data)
    by_package = {}
    for key in items:
        by_package.setdefault(f"{key[0]}:{key[1]}", []).append(key)
    hits, total = [], 0
    with zipfile.ZipFile(archive) as z:
        for info in z.infolist():
            total += 1
            text = z.read(info)
            advisory = json.loads(text)
            if advisory.get("withdrawn"):
                continue
            for entry in advisory.get("affected", []):
                for key in by_package.get(entry.get("package", {}).get("name", ""), []):
                    if affected(key[2], entry):
                        hits.append((key, advisory["id"], (advisory.get("summary") or "")[:140]))
    return sorted(set(hits)), total, hashlib.sha256(data).hexdigest()


def main() -> int:
    items = locked()
    for key, item in items.items():
        item["license"] = license_of(*key)
        item["purl"] = "pkg:maven/{}/{}@{}".format(*key)
    hits, total, digest = vulnerabilities(items)
    components = [NATIVE] + APP_NATIVE + [items[k] for k in sorted(items)]
    runtime = [c for c in components if "runtime" in c["scopes"]]
    bom = {
        "bomFormat": "CycloneDX", "specVersion": "1.6", "version": 1,
        "metadata": {"component": {"type": "library", "group": "com.elonext.poco", "name": "app" if APP else "battery" if BATTERY else "voice" if VOICE else "engine", "version": "0.1.0", "bom-ref": "poco-app" if APP else "poco-battery" if BATTERY else "poco-voice" if VOICE else "poco-engine"}},
        "components": [
            {
                "type": "library", "bom-ref": c["purl"], "group": c["group"], "name": c["name"], "version": c["version"], "purl": c["purl"],
                "scope": "required" if "runtime" in c["scopes"] else "excluded",
                "licenses": [{"license": {"name": c["license"]}}],
                **({"hashes": [{"alg": "SHA-256", "content": c["sha256"]}]} if "sha256" in c else {}),
            }
            for c in components
        ],
    }
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "sbom.cdx.json").write_text(json.dumps(bom, indent=1, ensure_ascii=False) + "\n")
    severe = [h for h in hits if "runtime" in items[h[0]]["scopes"]]
    (OUT / "vulnerabilities.json").write_text(json.dumps({
        "source": OSV, "sourceSha256": digest, "checkedAt": datetime.date.today().isoformat(), "advisoriesRead": total, "componentsChecked": len(items),
        "runtime": [{"component": ":".join(k), "id": i, "summary": s} for k, i, s in severe],
        "developmentOnly": [{"component": ":".join(k), "id": i, "summary": s} for k, i, s in hits if (k, i, s) not in severe],
        "limitations": ("llama.cpp, sherpa-onnx, ONNX Runtime, espeak-ng, " if APP else "") + "cpu_features 0.9.0 e as ferramentas de build (AGP, Gradle, NDK) não constam da base Maven consultada.",
    }, indent=1, ensure_ascii=False) + "\n")
    lines = ["# Licenças de terceiros", "", "Gerado por `python3 tools/security/supply_chain.py` a partir dos arquivos de trava e dos POMs. Não edite à mão.", "",
             "## Distribuídos com a biblioteca", "", "| Componente | Versão | Licença |", "|---|---|---|"]
    lines += [f"| {c['group']}:{c['name']} | {c['version']} | {c['license']} |" for c in runtime]
    lines += ["", "O texto da Apache-2.0 deve acompanhar o aplicativo que incorporar o AAR.", "", "## Somente desenvolvimento e testes", "", "| Componente | Versão | Licença |", "|---|---|---|"]
    lines += [f"| {c['group']}:{c['name']} | {c['version']} | {c['license']} |" for c in components if "runtime" not in c["scopes"]]
    lines += ["", "## Conteúdo do AI-LABS", "", "As skills e os agentes copiados para `.claude/` têm origem, versão, hash e licença em `registry/ai-labs.lock.json`.", ""]
    if APP:
        lines += ["## GPL-3.0", "", "A biblioteca de voz inclui o espeak-ng. Uso próprio não cria obrigação; entregar o APK a outras pessoas exige cumprir a GPL-3.0.", ""]
    if NEURAL:
        models = json.loads((ROOT / "models/catalog.json").read_text("utf-8"))["models"]
        lines += ["## Modelos de exemplo", "",
                  "Dados: *Optical Recognition of Handwritten Digits*, E. Alpaydin e C. Kaynak, UCI Machine Learning Repository, CC BY 4.0. Só acompanham os testes e o app de prova.", "",
                  "| Modelo | Versão | Licença |", "|---|---|---|", *(f"| {m['id']} | {m['version']} | {m['license']} |" for m in models), ""]
    NOTICES.write_text("\n".join(lines))
    unknown = [c["purl"] for c in runtime if "DESCONHECIDA" in c["license"] or "NÃO MAPEADA" in c["license"]]
    dev_unknown = [c["purl"] + " " + c["license"] for c in components if c not in runtime and ("DESCONHECIDA" in c["license"] or "NÃO MAPEADA" in c["license"])]
    print(f"componentes={len(components)} runtime={len(runtime)} avisos_lidos={total} vuln_runtime={len(severe)} vuln_dev={len(hits) - len(severe)}")
    print("licença não resolvida (runtime):", unknown, "| (dev):", dev_unknown)
    return 1 if severe or unknown else 0


if __name__ == "__main__":
    sys.exit(main())
