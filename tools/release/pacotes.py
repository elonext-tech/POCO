#!/usr/bin/env python3
"""Monta os pacotes opcionais (um ZIP por pacote) que a NEXUS serve em GET /v1/packs/{nome}.

uso: pacotes.py PASTA_DOS_MODELOS SAIDA [--fixar]

Cada arquivo é conferido com o catálogo (app/src/main/assets/models.json) antes de entrar. O ZIP sai sempre igual: mesma
ordem, mesma data, sem extras. Com --fixar, o tamanho e o SHA-256 do ZIP ficam gravados no catálogo: o aplicativo só
aceita aquele arquivo. Os pacotes têm só dados e não vão para o repositório.
"""
import hashlib, json, os, sys, zipfile

CATALOGO = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../app/src/main/assets/models.json")
PACOTES = {"parakeet-v3-compacto": "voz-sem-internet", "supertonic-3-compacto": "vozes-titan-nova"}


def soma(caminho):
    h = hashlib.sha256()
    with open(caminho, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
    return h.hexdigest()


def montar(modelo, pasta, destino):
    """Escreve o ZIP do modelo e devolve {"name", "sizeBytes", "sha256"}."""
    with zipfile.ZipFile(destino, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for f in sorted(modelo["files"], key=lambda x: x["path"]):
            origem = os.path.join(pasta, f["path"])
            if os.path.getsize(origem) != f["sizeBytes"] or soma(origem) != f["sha256"]: raise SystemExit(f"{origem} não é o do catálogo")
            i = zipfile.ZipInfo(f["path"], (2020, 1, 1, 0, 0, 0)); i.compress_type = zipfile.ZIP_DEFLATED; i.external_attr = 0o644 << 16
            with open(origem, "rb") as a, z.open(i, "w", force_zip64=False) as b:
                for p in iter(lambda: a.read(1 << 20), b""): b.write(p)
    return {"name": PACOTES[modelo["id"]], "sizeBytes": os.path.getsize(destino), "sha256": soma(destino)}


def main(modelos, saida, fixar=False):
    with open(CATALOGO, encoding="utf-8") as f: catalogo = json.load(f)
    os.makedirs(saida, exist_ok=True)
    for m in catalogo["models"]:
        if m["id"] not in PACOTES: continue
        p = montar(m, os.path.join(modelos, m["id"] + ".d"), os.path.join(saida, PACOTES[m["id"]] + ".zip"))
        if fixar: m["pack"] = p
        elif m.get("pack") != p: raise SystemExit(f"{p['name']}: o pacote não é o do catálogo (use --fixar para trocar)")
        print(f"{p['name']}.zip {p['sizeBytes']} {p['sha256']}")
    if fixar:
        with open(CATALOGO, "w", encoding="utf-8") as f: json.dump(catalogo, f, ensure_ascii=False, indent=1); f.write("\n")


if __name__ == "__main__":
    a = [x for x in sys.argv[1:] if x != "--fixar"]
    if len(a) != 2: sys.exit(__doc__)
    main(*a, fixar="--fixar" in sys.argv)
