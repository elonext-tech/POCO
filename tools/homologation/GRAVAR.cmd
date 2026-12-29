@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0gravar-ghost.ps1" %*
pause
