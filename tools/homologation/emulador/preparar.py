#!/usr/bin/env python3
"""Peças que só o emulador usa. Nada daqui entra no APK entregue nem no Git.

  preparar.py bibliotecas PASTA   bibliotecas de voz em x86_64: PASTA/x86_64/*.so, para -Ppoco.emulator.libs=PASTA
  preparar.py modelos PASTA       detector, reconhecedor e voz pequenos do catálogo, na forma que o aplicativo reconhece em files/models

Tudo tem SHA-256 conferido: o das bibliotecas está aqui; o dos modelos, em app/src/main/assets/models.json.
"""
import glob, hashlib, json, os, re, shutil, subprocess, sys, tarfile, tempfile, urllib.request

RAIZ = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
SHERPA = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-v1.13.8-android.tar.bz2"
# As mesmas versões do APK (sherpa-onnx 1.13.8 e ONNX Runtime 1.28.2), compiladas pelo projeto de origem para x86_64.
BIBLIOTECAS = {
    "libonnxruntime.so": "087e84297cad64acb823c3d901d6e0cc934e91add7cdb20da802cd1c0bea5c3e",
    "libsherpa-onnx-jni.so": "1dc24c88fb364f1022a5217b70ab3bc3c9cae3120ae2e1ed358e1f68ed120b04",
}
# Os menores do catálogo que ouvem e falam: provam o caminho, não a precisão da voz entregue.
MODELOS = ["silero-vad-v5", "whisper-base-int8", "espeak-ng-data-pt", "piper-pt-br-cadu-medium"]


def sha256(caminho):
    h = hashlib.sha256()
    with open(caminho, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
    return h.hexdigest()


def baixar(url, destino, esperado=None):
    """Um arquivo já conferido não é baixado de novo; um errado nunca fica no lugar."""
    if esperado and os.path.isfile(destino) and sha256(destino) == esperado: return destino
    os.makedirs(os.path.dirname(destino), exist_ok=True)
    parte = destino + ".parte"
    for tentativa in range(3):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"user-agent": "elonext-teste"}), timeout=120) as r, open(parte, "wb") as f: shutil.copyfileobj(r, f)
            break
        except OSError as e:
            if tentativa == 2: raise
            print("de novo:", url, e, flush=True)
    if esperado and sha256(parte) != esperado:
        os.remove(parte); raise SystemExit("SHA-256 diferente do esperado: " + url)
    os.replace(parte, destino)
    return destino


def ponte(saida):
    """libelxort.so em x86_64, com a mesma receita de assistant/native-runtime/build-ort-jni.sh."""
    casa = os.environ.get("ANDROID_HOME", "/opt/android-sdk")
    achados = sorted(glob.glob(os.path.join(casa, "ndk", "*", "toolchains/llvm/prebuilt/linux-x86_64/bin/x86_64-linux-android26-clang")))
    if not achados: raise SystemExit("falta o NDK em " + casa)
    clang, nativo = achados[-1], os.path.join(RAIZ, "assistant")
    subprocess.run([clang, "-shared", "-fPIC", "-O2", "-fvisibility=hidden", "-I" + nativo + "/third_party/onnxruntime/include", nativo + "/native-runtime/ort/elxort_jni.c",
                    "-L" + saida, "-l:libonnxruntime.so", "-llog", "-Wl,-z,max-page-size=16384", "-Wl,--build-id=none", "-Wl,-soname,libelxort.so", "-o", saida + "/libelxort.so"], check=True)


def bibliotecas(pasta):
    saida = os.path.join(pasta, "x86_64")
    os.makedirs(saida, exist_ok=True)
    if not all(os.path.isfile(os.path.join(saida, n)) and sha256(os.path.join(saida, n)) == h for n, h in BIBLIOTECAS.items()):
        with tempfile.TemporaryDirectory() as t:
            with tarfile.open(baixar(SHERPA, os.path.join(t, "sherpa.tar.bz2"))) as pacote:
                for m in pacote:
                    nome = os.path.basename(m.name)
                    if not m.isfile() or nome not in BIBLIOTECAS or os.path.basename(os.path.dirname(m.name)) != "x86_64": continue
                    with pacote.extractfile(m) as de, open(os.path.join(saida, nome), "wb") as para: shutil.copyfileobj(de, para)   # só o conteúdo: o caminho do pacote não é usado
        for n, h in BIBLIOTECAS.items():
            if sha256(os.path.join(saida, n)) != h: raise SystemExit("SHA-256 diferente do esperado: " + n)
    ponte(saida)
    print("bibliotecas prontas em", saida)


def nome(modelo):
    """Como ModelSpec.fileName(): pasta .d quando são vários arquivos, .bin quando é um."""
    return modelo["id"] + (".d" if modelo.get("files") else ".bin")


def modelos(pasta):
    with open(os.path.join(RAIZ, "app/src/main/assets/models.json"), encoding="utf-8") as f: catalogo = json.load(f)
    todos = {m["id"]: m for m in (catalogo if isinstance(catalogo, list) else catalogo["models"])}
    for i in MODELOS:
        m = todos[i]
        for a in m.get("files") or [{"path": "", "url": m["url"], "sha256": m["sha256"]}]:
            if not re.fullmatch(r"[\w./-]*", a["path"]) or ".." in a["path"]: raise SystemExit("caminho estranho no catálogo: " + a["path"])
            baixar(a["url"], os.path.join(pasta, nome(m), a["path"]).rstrip("/"), a["sha256"])
        print("pronto:", i, flush=True)


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] not in ("bibliotecas", "modelos"): raise SystemExit(__doc__)
    globals()[sys.argv[1]](os.path.abspath(sys.argv[2]))
