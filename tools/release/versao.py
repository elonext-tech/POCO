#!/usr/bin/env python3
"""Escolhe a versão da compilação e tira as novidades do CHANGELOG. Uso: versao.py SERVIDOR PASTA_DE_SAIDA PACOTE

Vale a de app/VERSION. Se ela já foi publicada para o mesmo pacote, usa a seguinte, sem ninguém editar nada: o Android só aceita número maior.
"""
import json, os, re, sys, urllib.request

RAIZ = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
codigo = lambda v: v[0] * 10000 + v[1] * 100 + v[2]


def proxima(v, publicadas):
    """publicadas: versionCodes já usados. Cada parte vai até 99, para o número nunca pular de casa."""
    v = list(v)
    while codigo(v) <= max(publicadas, default=0):
        v[2] += 1
        if v[2] > 99: v[1], v[2] = v[1] + 1, 0
        if v[1] > 99: v[0], v[1] = v[0] + 1, 0
    return v


def usados(central, pacote):
    """last_codes traz o maior número de cada pacote, mesmo retirado; a lista pública, só o que está no ar."""
    return [central["last_codes"][pacote]] if pacote in central.get("last_codes", {}) else [i["version_code"] for i in central["items"] if i["package"] == pacote]


def novidades(texto, teste=False, limite=3500):
    """Os itens da primeira versão do aplicativo no histórico, sem o que está entre crases, que é para quem desenvolve. O que fala do ELONEXT TESTE só sai nele."""
    m = re.search(r"^## Aplicativo.*?\n(.*?)(?=^## |\Z)", texto, re.S | re.M)
    linhas = [re.sub(r"\s*\([^()]*`[^()]*\)", "", l) for l in (m.group(1) if m else "").strip().splitlines() if l.startswith("- ")]
    return "\n".join(l for l in linhas if "`" not in l and (teste or "elonext teste" not in l.lower()))[:limite].strip()


def main():
    servidor, saida, pacote = sys.argv[1:]
    with open(os.path.join(RAIZ, "app/VERSION"), encoding="utf-8") as f: atual = [int(x) for x in f.read().strip().split(".")]
    with urllib.request.urlopen(urllib.request.Request(servidor + "/v1/downloads", headers={"user-agent": "elonext-release"}), timeout=30) as r: central = json.load(r)
    v = proxima(atual, usados(central, pacote)); nome, antes = ".".join(map(str, v)), ".".join(map(str, atual))
    if nome != antes:
        for arquivo in ("app/VERSION", "assistant/integration/elonext-bridge.json"):
            p = os.path.join(RAIZ, arquivo)
            with open(p, encoding="utf-8") as f: t = f.read()
            with open(p, "w", encoding="utf-8") as f: f.write(t.replace(antes, nome))
    os.makedirs(saida, exist_ok=True)
    with open(os.path.join(RAIZ, "CHANGELOG.md"), encoding="utf-8") as f: notas = novidades(f.read(), pacote.endswith(".homologacao"))
    with open(os.path.join(saida, "versao.json"), "w", encoding="utf-8") as f: json.dump({"platform": "android", "version_code": codigo(v), "version_name": nome, "notes": notas}, f, ensure_ascii=False)
    print("versão", nome, codigo(v))


if __name__ == "__main__": main()
