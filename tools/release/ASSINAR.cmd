@echo off
title Assinar o ELONEXT
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0assinar-elonext.ps1" %*
echo.
pause
