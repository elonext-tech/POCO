#!/usr/bin/env python3
"""Põe no APK o indispensável: saber quando há fala, ler textos e reconhecer o rosto do dono.

Uso: completar.py APK_DE_ENTRADA PASTA_DOS_MODELOS APK_DE_SAIDA [--baixar] [--sem ID ...]

Com --baixar, o que falta na pasta vem do endereço fixo do catálogo.

Cada arquivo é conferido com app/src/main/assets/models.json (tamanho e SHA-256) antes de entrar. O resultado não está
assinado: alinhe com zipalign e assine com apksigner depois. A pasta segue o nome que o aplicativo usa (<id>.d/ ou <id>.bin).

O reconhecimento de voz e as vozes TITAN e NOVA são pacotes opcionais, servidos pela NEXUS (pacotes.py), e nunca entram
aqui. Sons do ambiente e gestos são baixados por quem pedir. O APK completo não passa de LIMITE.
"""
import argparse, hashlib, json, os, shutil, sys, urllib.request, zipfile
from concurrent.futures import ThreadPoolExecutor

FABRICA = ["silero-vad-v5", "ocr-ppocr-latin", "face-owner-yunet-sface-int8"]
LIMITE = 50_000_000


def sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
    return h.hexdigest()


def catalogo():
    raiz = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
    return {m["id"]: m for m in json.load(open(os.path.join(raiz, "app/src/main/assets/models.json"), encoding="utf-8"))["models"]}


def baixa(url, destino, tamanho):
    os.makedirs(os.path.dirname(destino) or ".", exist_ok=True)
    with urllib.request.urlopen(url, timeout=60) as r, open(destino + ".parte", "wb") as w:
        for b in iter(lambda: r.read(1 << 20), b""):
            w.write(b)
            if w.tell() > tamanho: sys.exit("maior que o declarado: " + url)
    os.replace(destino + ".parte", destino)


def main():
    a = argparse.ArgumentParser()
    a.add_argument("apk"); a.add_argument("modelos"); a.add_argument("saida"); a.add_argument("--sem", nargs="*", default=[]); a.add_argument("--baixar", action="store_true")
    o = a.parse_args()
    todos, entra = catalogo(), []
    for i in FABRICA:
        if i in o.sem: continue
        m = todos[i]
        for f in m.get("files") or [{"path": "", "url": m["url"], "sha256": m["sha256"], "sizeBytes": m["sizeBytes"]}]:
            nome = i + ".d/" + f["path"] if f["path"] else i + ".bin"
            if o.baixar and not os.path.exists(os.path.join(o.modelos, nome)): baixa(f["url"], os.path.join(o.modelos, nome), f["sizeBytes"])
            entra.append((os.path.join(o.modelos, nome), "assets/modelos/" + nome, f))
    with ThreadPoolExecutor() as t: somas = list(t.map(lambda e: sha(e[0]), entra))
    for (p, _, f), s in zip(entra, somas):
        if s != f["sha256"] or os.path.getsize(p) != f["sizeBytes"]: sys.exit("não confere com o catálogo: " + p)
    shutil.copyfile(o.apk, o.saida)
    with zipfile.ZipFile(o.saida, "a", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        if any(n.startswith("assets/modelos/") for n in z.namelist()): sys.exit("o APK de entrada já tem modelos")
        for p, nome, _ in entra:
            i = zipfile.ZipInfo(nome, (1981, 1, 1, 1, 1, 2))
            i.external_attr = 0o644 << 16; i.compress_type = zipfile.ZIP_DEFLATED; i.file_size = os.path.getsize(p)
            with open(p, "rb") as r, z.open(i, "w") as w: shutil.copyfileobj(r, w, 1 << 20)
    if os.path.getsize(o.saida) >= LIMITE: sys.exit(f"o APK ficou com {os.path.getsize(o.saida)} bytes; o limite é {LIMITE}")
    print(len(entra), "arquivos,", sum(f["sizeBytes"] for _, _, f in entra), "bytes de modelos;", os.path.getsize(o.saida), "bytes de APK")


if __name__ == "__main__": main()
