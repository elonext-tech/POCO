#!/usr/bin/env bash
# Monta o BAT único: montar_bat.sh <apk debug> <áudio .ogg> <pasta de saída> [IP:PORTA inicial] [ids já corrigidos, como M3=0.13.3,R2=0.13.3]
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
aapt=$(ls -d "${ANDROID_HOME:-/opt/android-sdk}"/build-tools/*/aapt2 | tail -1)
python3 - "$here/auto.ps1" "$1" "$2" "$3" "$("$aapt" dump badging "$1" | head -1)" "${4:-}" "${5:-}" <<'P'
import base64, hashlib, re, sys
fonte, apk, audio, pasta, ficha, endereco, corrigidos = sys.argv[1:8]
codigo = re.search(r"versionCode='(\d+)'", ficha)[1]; v = re.search(r"versionName='([\d.]+)", ficha)[1]
saida = f"{pasta}/ELONEXT-Teste-Automatico-{v}.bat"; s = open(fonte, encoding="ascii").read()
mapa = "; ".join('"%s" = "%s"' % tuple(x.split("=")) for x in corrigidos.split(",") if x)
for k, x in {"@VERSAO@": v, "@CODIGO@": codigo, "@CONHECIDOS@": mapa, "@SHA@": hashlib.sha256(open(apk, "rb").read()).hexdigest(), "@ENDERECO@": endereco}.items():
    s = s.replace(k, x)
# O cmd lê até "exit /b"; o PowerShell executa o que vem depois da última marca.
cabeca = r'''@echo off
title ELONEXT - teste automatico e silencioso
cd /d "%~dp0"
set "ELX_ARQUIVO=%~f0"
set "ELX_PASTA=%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -Command "$t=[IO.File]::ReadAllText($env:ELX_ARQUIVO); & ([scriptblock]::Create($t.Substring($t.LastIndexOf('#ELX'+'-INICIO'))))"
echo.
pause
exit /b
'''
dado = base64.b64encode(open(audio, "rb").read()).decode()
t = cabeca + "#ELX-INICIO\n$AudioTeste = '" + dado + "'\n" + s
open(saida, "w", encoding="ascii", newline="").write(t.replace("\n", "\r\n")); print(saida)
uso = f"{pasta}/ELONEXT-Medir-Uso-Real-{v}.bat"   # o mesmo arquivo, so observando por 15 minutos
open(uso, "w", encoding="ascii", newline="").write(f'@echo off\r\nset "ELX_JOGO=15"\r\ncall "%~dp0ELONEXT-Teste-Automatico-{v}.bat"\r\n'); print(uso)
P
