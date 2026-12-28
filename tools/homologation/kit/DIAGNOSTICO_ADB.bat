@echo off
title ELONEXT - conexao com o celular
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0iniciar.ps1" -Diagnostico
echo.
pause
