#!/usr/bin/env python3
"""Põe os modelos dentro do APK, para o aplicativo funcionar sem baixar nada.

Uso: completar.py APK_DE_ENTRADA PASTA_DOS_MODELOS APK_DE_SAIDA [--sem ID ...]
     completar.py --conferir APK     (o APK traz todos os modelos do próprio catálogo? É o que separa o completo do APK-base)

Cada arquivo é conferido com app/src/main/assets/models.json (tamanho e SHA-256) antes de entrar. O resultado não está
assinado: alinhe com zipalign e assine com apksigner depois. A pasta segue o nome que o aplicativo usa (<id>.d/ ou <id>.bin).

Entra só o indispensável, comprimido. Reconhecimento e voz ("inApp" no catálogo) são lidos direto do APK, sem segunda
cópia no celular; como foram gerados está em tools/release/modelos/. Os demais, pequenos, são extraídos na primeira abertura.
"""
import argparse, hashlib, json, os, shutil, sys, zipfile
from concurrent.futures import ThreadPoolExecutor

# Ouvir, falar, ler, reconhecer o dono, sons e gestos. Os outros, pequenos, ficam em Ajustes › Armazenamento, só quando a pessoa pedir.
FABRICA = ["silero-vad-v5", "parakeet-v3-compacto", "supertonic-3-compacto", "ocr-ppocr-latin", "face-owner-yunet-sface-int8",
           "sounds-ced-tiny-int8", "vision-hands-mediapipe"]


def sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
    return h.hexdigest()


def catalogo():
    raiz = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
    return {m["id"]: m for m in json.load(open(os.path.join(raiz, "app/src/main/assets/models.json"), encoding="utf-8"))["models"]}


def conferir(apk):
    """Lê o catálogo de dentro do APK, não o desta pasta. Devolve o que falta ou não confere."""
    with zipfile.ZipFile(apk) as z:
        todos = {m["id"]: m for m in json.loads(z.read("assets/models.json"))["models"]}; dentro, erros = set(z.namelist()), []
        for i in FABRICA:
            for f in todos[i].get("files") or [{"path": "", "sha256": todos[i]["sha256"]}]:
                nome = "assets/modelos/" + i + (".d/" + f["path"] if f["path"] else ".bin")
                if nome not in dentro: erros.append("falta " + nome); continue
                h = hashlib.sha256()
                with z.open(nome) as r:
                    for b in iter(lambda: r.read(1 << 20), b""): h.update(b)
                if h.hexdigest() != f["sha256"]: erros.append("não confere " + nome)
    return erros


def main():
    if sys.argv[1:2] == ["--conferir"]:
        erros = conferir(sys.argv[2])
        if erros: sys.exit("Este APK não está completo:\n" + "\n".join(erros))
        print("APK completo:", os.path.getsize(sys.argv[2]), "bytes, todos os modelos conferem"); return
    a = argparse.ArgumentParser()
    a.add_argument("apk"); a.add_argument("modelos"); a.add_argument("saida"); a.add_argument("--sem", nargs="*", default=[])
    o = a.parse_args()
    todos, entra = catalogo(), []
    for i in FABRICA:
        if i in o.sem: continue
        m = todos[i]
        for f in m.get("files") or [{"path": "", "sha256": m["sha256"], "sizeBytes": m["sizeBytes"]}]:
            nome = i + ".d/" + f["path"] if f["path"] else i + ".bin"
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
    print(len(entra), "arquivos,", sum(f["sizeBytes"] for _, _, f in entra), "bytes de modelos;", os.path.getsize(o.saida), "bytes de APK")


if __name__ == "__main__": main()
