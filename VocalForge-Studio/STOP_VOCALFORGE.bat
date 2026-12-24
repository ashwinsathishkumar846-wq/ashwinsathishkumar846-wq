@echo off
setlocal EnableExtensions DisableDelayedExpansion
title VocalForge Studio - Stop
cd /d "%~dp0"
if not exist "%~dp0.venv\Scripts\python.exe" (
  echo  VocalForge is not installed in this folder.
  exit /b 0
)
"%~dp0.venv\Scripts\python.exe" "%~dp0scripts\stop.py" %*
timeout /t 2 /nobreak >nul 2>nul
exit /b 0
