@echo off
title ELONEXT - testes no celular
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0iniciar.ps1"
echo.
echo Os relatorios ficam na pasta "relatorio".
pause
