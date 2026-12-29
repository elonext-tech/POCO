#!/usr/bin/env python3
"""Entrega a compilação aprovada à central, dentro do GitHub Actions. Uso: enviar.py SERVIDOR ARQUIVO VERSAO_JSON

Não há segredo: o Actions emite uma credencial de curta duração. A segunda, com a soma do arquivo dentro, é a declaração que o computador
que assina confere antes de assinar.
"""
import hashlib, json, os, sys, time, urllib.error, urllib.parse, urllib.request

PARTE = 2 << 20
sha = lambda b: hashlib.sha256(b).hexdigest()


def pede(url, metodo="GET", corpo=None, credencial=None, tipo="application/json"):
    for vez in range(5):
        r = urllib.request.Request(url, corpo, {"content-type": tipo, "user-agent": "elonext-release", **({"authorization": "Bearer " + credencial} if credencial else {})}, method=metodo)
        try:
            with urllib.request.urlopen(r, timeout=120) as x: return json.load(x)
        except urllib.error.HTTPError as x:
            texto = x.read().decode(errors="replace")[:500]
            if x.code != 429 and x.code < 500 or vez == 4: sys.exit(f"A central recusou ({x.code}): {texto}")
        except OSError:
            if vez == 4: raise
        time.sleep(2 ** vez)


def credencial(publico):
    r = pede(os.environ["ACTIONS_ID_TOKEN_REQUEST_URL"] + "&audience=" + urllib.parse.quote(publico, safe=""), credencial=os.environ["ACTIONS_ID_TOKEN_REQUEST_TOKEN"])
    return r["value"]


def main():
    servidor, arquivo, versao = sys.argv[1:]
    with open(arquivo, "rb") as f: dado = f.read()
    with open(versao, encoding="utf-8") as f: b = json.load(f)
    partes = [dado[i:i + PARTE] for i in range(0, len(dado), PARTE)]; quem = credencial(servidor)
    for p in partes: pede(f"{servidor}/v1/builds/{sha(p)}", "PUT", p, quem, "application/octet-stream")
    b.update(size=len(dado), sha256=sha(dado), hashes=[sha(p) for p in partes], proof=credencial("elonext-build:" + sha(dado)))
    r = pede(servidor + "/v1/builds", "POST", json.dumps(b).encode(), credencial(servidor)); print("Entregue:", b["platform"], b["version_name"], "canal", r["channel"], "SHA-256", b["sha256"])


if __name__ == "__main__": main()
