#!/usr/bin/env python3
"""Instala uma versão antiga, usa, instala a nova por cima e confere que nada se perdeu. Uso: atualizar.py ANTIGA.apk NOVA.apk

Só em emulador com root (imagem google_apis): lê o banco do aplicativo. Os dois APKs têm a mesma chave de teste. Emulador não é celular:
prova a troca de versão e a migração dos dados; não prova desempenho, voz nem o comportamento de cada fabricante.
"""
import os, re, shutil, sqlite3, subprocess, sys, tempfile, time

P = "tech.elonext.ai.homologacao"; CASA = "/data/data/" + P
PEDIDOS = ["lembre que minha cor favorita é azul", "anota comprar pão e café", "cria uma tarefa revisar o contrato"]


def adb(*a, certo=True):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace", timeout=420)
    if certo and r.returncode: sys.exit(f"adb {' '.join(a)[:120]}: {r.stdout}{r.stderr}")
    return r.stdout


def instala(apk):
    r = subprocess.run(["adb", "install", "-r", "-g", apk], capture_output=True, text=True, errors="replace", timeout=420)
    print("instalar", os.path.basename(apk), (r.stdout + r.stderr).strip()[-300:]); return "Success" in r.stdout


def desiste(porque): print(adb("logcat", "-d", "-b", "crash", certo=False)[-4000:]); sys.exit(porque)


def pronta():
    """Espera o banco ter as tabelas: a primeira abertura num emulador pode passar de meio minuto."""
    for _ in range(30):
        if adb("shell", f"ls {CASA}/databases/elonext.db 2>/dev/null", certo=False).strip() and adb("shell", "pidof", P, certo=False).strip(): time.sleep(12); return
        time.sleep(3)
    desiste("o aplicativo não abriu")


def pacote(campo): m = re.search(campo + r"=(\S+(?: \d\d:\d\d:\d\d)?)", adb("shell", "dumpsys", "package", P)); return m and m.group(1)


def abre(): adb("shell", "monkey", "-p", P, "-c", "android.intent.category.LAUNCHER", "1", certo=False); pronta()


def pede(t): adb("shell", f"am start -W -n {P}/tech.elonext.ai.app.TestEntry --es pedido '{t}'", certo=False); time.sleep(10)


def fotografa():
    """Linhas por tabela, versão do esquema e os textos guardados. O aplicativo é parado antes, para o banco estar inteiro."""
    adb("shell", "am", "force-stop", P); time.sleep(2); d = tempfile.mkdtemp(); tudo = {}
    try:
        for n in adb("shell", f"ls {CASA}/databases").split():
            if n.endswith(".db") or "-" in n: adb("pull", f"{CASA}/databases/{n}", d + "/" + n, certo=False)
        for n in sorted(os.listdir(d)):
            if not n.endswith(".db"): continue
            b = sqlite3.connect(d + "/" + n); b.text_factory = lambda x: x.decode(errors="replace")
            if b.execute("PRAGMA integrity_check").fetchone()[0] != "ok": sys.exit("banco corrompido: " + n)
            for (t,) in b.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '%_fts%'").fetchall():
                tudo[n + ":" + t] = [" ".join(str(c) for c in l) for l in b.execute(f'SELECT * FROM "{t}"')]
            tudo[n + ":esquema"] = [str(b.execute("PRAGMA user_version").fetchone()[0])]; b.close()
    finally: shutil.rmtree(d)
    return tudo


def main():
    antiga, nova = sys.argv[1:]; adb("root", certo=False); time.sleep(3); adb("wait-for-device"); adb("uninstall", P, certo=False); adb("logcat", "-c", certo=False)
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    if not instala(antiga): sys.exit("a versão antiga não instalou")
    abre(); [pede(t) for t in PEDIDOS]; antes, nasceu, de = fotografa(), pacote("firstInstallTime"), pacote("versionName")
    guardado = lambda f: [t for t in ("azul", "pão", "contrato") if any(t in l for k, ls in f.items() if not re.search("history|message|event|diag", k) for l in ls)]
    print("antes:", de, {k: len(v) for k, v in antes.items() if v}); tinha = guardado(antes)
    if not tinha: desiste("a versão antiga não guardou nada: a prova não valeria")
    if not instala(nova): desiste("FALHOU: a versão nova não instala por cima")
    abre(); pede("qual é a minha cor favorita"); depois, para = fotografa(), pacote("versionName"); erros = []
    print("depois:", para, {k: len(v) for k, v in depois.items() if v})
    if pacote("firstInstallTime") != nasceu: erros.append("o Android tratou como instalação nova")
    if de == para: erros.append("a versão não mudou")
    for t in tinha:
        if t not in guardado(depois): erros.append("sumiu o que falava de " + t)
    queda = [l for l in adb("logcat", "-d", "-b", "crash", certo=False).splitlines() if P in l]
    if queda: erros.append("caiu: " + queda[0][:200])
    if not adb("shell", "pidof", P, certo=False).strip(): abre()
    if not adb("shell", "pidof", P, certo=False).strip(): erros.append("não fica aberto")
    if erros: print(adb("logcat", "-d", "-b", "crash", certo=False)[-3000:]); sys.exit("FALHOU: " + "; ".join(erros))
    print(f"PASSOU: {de} → {para}, dados mantidos: {', '.join(tinha)}")


main()
