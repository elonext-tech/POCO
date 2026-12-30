#!/usr/bin/env python3
"""Fotografa os nove estados do robô e as telas principais, no claro e no escuro, com letra comum e grande. Uso: telas.py PASTA

O aplicativo de teste já está instalado e aberto. As fotos servem para uma pessoa comparar com o design aprovado; aqui só se confere que
cada tela abre, não cai e não fica vazia. Também mede a abertura fria, os quadros e a memória do EMULADOR, que não valem como os de um celular.
"""
import os, re, subprocess, sys, time

P = "tech.elonext.ai.homologacao"; E = f"{P}/tech.elonext.ai.app.TestEntry"; M = f"{P}/tech.elonext.ai.app.MainActivity"
ESTADOS = "IDLE LISTENING THINKING RESPONDING EXECUTING SUCCESS ATTENTION ERROR SILENT".split()
TELAS = ["Início", "Conversa", "Voz", "Personalidade", "Rotinas", "Privacidade", "Proteção", "Aparência", "Integrações", "Diagnóstico", "Ajustes", "Permissões", "Sobre"]


def adb(*a, bruto=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=200); return r.stdout if bruto else r.stdout.decode(errors="replace")


def foto(pasta, nome):
    b = adb("exec-out", "screencap", "-p", bruto=True)
    with open(f"{pasta}/{nome}.png", "wb") as f: f.write(b)
    return len(b)


def textos():
    adb("shell", "uiautomator", "dump", "/sdcard/u.xml"); return [t for t in re.findall(r'text="([^"]+)"', adb("shell", "cat", "/sdcard/u.xml"))]


def main():
    pasta = sys.argv[1]; os.makedirs(pasta, exist_ok=True); erros = []; adb("logcat", "-c")
    for tema, escuro in (("escuro", "yes"), ("claro", "no")):
        adb("shell", "cmd", "uimode", "night", escuro); time.sleep(3)
        for e in ESTADOS if tema == "escuro" else ("IDLE", "LISTENING"):
            adb("shell", f"am start -W -n {E} --es estado {e} --ef nivel 0.6"); time.sleep(3); foto(pasta, f"robo-{tema}-{e.lower()}")
        for letra in ("1.0", "1.5") if tema == "escuro" else ("1.0",):
            adb("shell", "settings", "put", "system", "font_scale", letra); time.sleep(2)
            for n, t in enumerate(TELAS):
                adb("shell", f"am start -W -n {M} --es open '{t}'"); time.sleep(2.5); foto(pasta, f"tela-{tema}-{letra}-{n:02d}")
                visto = textos(); print(tema, letra, t, "→", " | ".join(visto[:4])[:110])
                if len(visto) < 3: erros.append(f"{t} ({tema}, letra {letra}) quase vazia")
    adb("shell", "settings", "put", "system", "font_scale", "1.0")
    for i in range(3):
        adb("shell", "am", "force-stop", P); time.sleep(2); m = re.search(r"TotalTime: (\d+)", adb("shell", f"am start -W -n {M}")); print("abertura fria no emulador:", m and m.group(1), "ms"); time.sleep(4)
    m = re.search(r"TOTAL PSS:\s+(\d+)", adb("shell", "dumpsys", "meminfo", P)); print("memória no emulador:", m and int(m.group(1)) // 1024, "MB")
    print("quadros no emulador:", re.findall(r"Janky frames: .*", adb("shell", "dumpsys", "gfxinfo", P))[:1])
    q = [l for l in adb("logcat", "-d", "-b", "crash").splitlines() if P in l]
    if q: erros.append("caiu: " + q[0][:200]); print(adb("logcat", "-d", "-b", "crash")[-3000:])
    if erros: sys.exit("FALHOU: " + "; ".join(erros))
    print("PASSOU:", len(os.listdir(pasta)), "fotos")


main()
