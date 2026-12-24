@echo off
setlocal EnableExtensions DisableDelayedExpansion
title VocalForge Studio - Benchmark
cd /d "%~dp0"
if not exist "%~dp0.venv\Scripts\python.exe" (
  echo  VocalForge is not installed yet. Run SETUP.bat first.
  pause
  exit /b 1
)
echo  Plug in the charger and close other programs. This takes a few minutes.
echo.
"%~dp0.venv\Scripts\python.exe" "%~dp0scripts\benchmark.py" %*
pause
