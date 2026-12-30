#!/usr/bin/env python3
"""Monta a pasta de modelos do APK: o que é nosso vem de guardados/ (Git LFS), o resto dos originais públicos.

Uso: refazer.py PASTA_DOS_MODELOS PASTA_DE_TRABALHO [--recriar]

Confere tudo com app/src/main/assets/models.json. Os arquivos compactados por nós já foram medidos e aprovados: são copiados, não refeitos.
--recriar compacta de novo a partir dos originais (dependências em requisitos.txt); só para um modelo novo. Um byte diferente do catálogo para tudo: nunca entra modelo parecido no lugar do certo.
"""
import hashlib, json, os, shutil, subprocess, sys, tarfile, time, urllib.request

AQUI = os.path.dirname(os.path.abspath(__file__))
FLEURS = "https://huggingface.co/datasets/google/fleurs/resolve/70bb2e84b976b7e960aa89f1c648e09c59f894dd/data/%s/audio/dev.tar.gz"
# De onde vêm as falas da calibração; a soma é a do arquivo baixado. Quais falas, uma por uma, está em falas.txt: com outras, o modelo sai outro.
FALAS = {"pt_br": "15f2a075859c3b6448e81c867f9c2a77694b3deab6b24ebc632de09bbf401838",
         "en_us": "2658fda72f199e12676ecac9415094667a4e14e149b146e568ea00b2a2f0954c",
         "es_419": "94f0f3d9fd89c0496385bf0991f2565410cc489a73dd18cafa0ee0177dc5c815",
         "fr_fr": "f2f065dec3b02212e27151c51162d2213df55d0a8efc6b88e36992673ddf66e6"}
OUVIR, FALAR = ("parakeet-v3-compacto", "parakeet-tdt-0.6b-v3-int8"), ("supertonic-3-compacto", "supertonic-3-int8")


def sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
    return h.hexdigest()


def certo(p, soma, tamanho=None): return os.path.exists(p) and (tamanho is None or os.path.getsize(p) == tamanho) and sha(p) == soma


def baixa(url, p, soma):
    if certo(p, soma): return p
    os.makedirs(os.path.dirname(p), exist_ok=True)
    for vez in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"user-agent": "elonext-release"}), timeout=120) as r, open(p + ".tmp", "wb") as f: shutil.copyfileobj(r, f, 1 << 20)
            break
        except OSError:
            if vez == 3: raise
            time.sleep(2 ** vez)
    if sha(p + ".tmp") != soma: os.remove(p + ".tmp"); sys.exit("o arquivo baixado não é o esperado: " + url)
    os.replace(p + ".tmp", p); return p


def catalogo():
    sys.path.insert(0, os.path.join(AQUI, ".."))
    from completar import FABRICA, OPCIONAIS, catalogo as le
    return FABRICA + OPCIONAIS, le()


def arquivos(m): return m.get("files") or [{"path": "", "url": m.get("url"), "sha256": m["sha256"], "sizeBytes": m["sizeBytes"]}]


def original(todos, id, obra):
    """O modelo público de onde sai o compacto."""
    for f in todos[id]["files"]: baixa(f["url"], os.path.join(obra, id, f["path"]), f["sha256"])
    return os.path.join(obra, id)


def roda(nome, *a): print(">", nome, flush=True); subprocess.run([sys.executable, os.path.join(AQUI, nome), *map(str, a)], check=True)


def ouvir(todos, obra, faltam):
    de = original(todos, OUVIR[1], obra); sai = os.path.join(obra, "ouvir"); os.makedirs(sai, exist_ok=True)
    if "encoder.int8.onnx" in faltam:
        falas = []; usadas = open(os.path.join(AQUI, "falas.txt")).read().split()
        for lingua, soma in FALAS.items():
            pasta = os.path.join(obra, "falas", lingua); nomes = {f.split("/")[1] for f in usadas if f.startswith(lingua + "/")}
            if not os.path.isdir(pasta):
                t = baixa(FLEURS % lingua, pasta + ".tar.gz", soma)
                with tarfile.open(t) as z: z.extractall(pasta + ".tmp", [m for m in z if m.isfile() and os.path.basename(m.name) in nomes], filter="data")
                os.replace(pasta + ".tmp", pasta); os.remove(t)
            achadas = [f for _, _, fs in os.walk(pasta) for f in fs]
            if sorted(achadas) != sorted(nomes): sys.exit(f"faltam falas da calibração em {lingua}: {len(achadas)} de {len(nomes)}")
            falas.append(f"{pasta}:{len(nomes)}")
        h = os.path.join(obra, "H"); roda("calibrar.py", f"{de}/encoder.int8.onnx", h, *falas); roda("quantizar.py", f"{de}/encoder.int8.onnx", h, f"{sai}/encoder.int8.onnx", 3, 3, 3); shutil.rmtree(h)
        # Cada processador arredonda um pouco diferente; o conserto devolve os bytes do arquivo medido. Quem aprova continua sendo o SHA-256.
        print("saiu da compactação:", sha(f"{sai}/encoder.int8.onnx"), flush=True); roda("conserto.py", "aplicar", f"{sai}/encoder.int8.onnx", os.path.join(AQUI, "encoder-conserto.npz"))
    return [sai, de]


def falar(todos, obra, faltam):
    de = original(todos, FALAR[1], obra); sai = os.path.join(obra, "falar"); os.makedirs(sai, exist_ok=True)
    for f in ("text_encoder.int8.onnx", "vector_estimator.int8.onnx"):
        if f in faltam: roda("enxugar_voz.py", f"{de}/{f}", f"{sai}/{f}")
    return [sai, de]


def main():
    recriar = '--recriar' in sys.argv; destino, obra = (os.path.abspath(a) for a in sys.argv[1:] if a != '--recriar'); fabrica, todos = catalogo(); os.makedirs(destino, exist_ok=True); os.makedirs(obra, exist_ok=True)
    for id in fabrica:
        m = todos[id]; onde = lambda f: os.path.join(destino, id + ".d", f["path"]) if f["path"] else os.path.join(destino, id + ".bin")
        faltam = [f for f in arquivos(m) if not certo(onde(f), f["sha256"], f["sizeBytes"])]
        if not faltam: print("já confere:", id); continue
        if id in (OUVIR[0], FALAR[0]) and not recriar:
            publicos = {f["sha256"]: f["url"] for o in (OUVIR[1], FALAR[1]) for f in todos[o]["files"]}
            for f in faltam:
                guardado = os.path.join(AQUI, "guardados", id, f["path"])
                if certo(guardado, f["sha256"], f["sizeBytes"]): os.makedirs(os.path.dirname(onde(f)), exist_ok=True); shutil.copyfile(guardado, onde(f))
                elif f["sha256"] in publicos: baixa(publicos[f["sha256"]], onde(f), f["sha256"])
                else: sys.exit(f"falta {id}/{f['path']} em guardados/, ou não confere. Rode: git -c lfs.fetchexclude= lfs pull --include='tools/release/modelos/guardados/**'")
            print("pronto, sem refazer:", id, flush=True); continue
        fontes = (ouvir if id == OUVIR[0] else falar)(todos, obra, {f["path"] for f in faltam}) if id in (OUVIR[0], FALAR[0]) else None
        for f in faltam:
            if fontes is None: baixa(f["url"], onde(f), f["sha256"]); continue
            de = next(p for p in (os.path.join(x, f["path"]) for x in fontes) if os.path.exists(p))
            if not certo(de, f["sha256"], f["sizeBytes"]): sys.exit(f"{id}/{f['path']} saiu diferente do catálogo: {sha(de)}, {os.path.getsize(de)} bytes")
            os.makedirs(os.path.dirname(onde(f)), exist_ok=True); shutil.copyfile(de, onde(f))
        print("pronto:", id, flush=True)


if __name__ == "__main__": main()
