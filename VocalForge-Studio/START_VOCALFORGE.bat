@echo off
setlocal EnableExtensions DisableDelayedExpansion
title VocalForge Studio
cd /d "%~dp0"
set "PY=%~dp0.venv\Scripts\python.exe"
if not exist "%PY%" (
  echo  VocalForge is not installed in this folder yet. Run SETUP.bat first.
  goto failed
)
"%PY%" -c "import sys" >nul 2>nul
if errorlevel 1 (
  echo  The installation is damaged, or the folder was moved. Run SETUP.bat again to repair it. Your recordings are kept.
  goto failed
)
"%PY%" "%~dp0scripts\launch.py" %*
if errorlevel 1 goto failed
exit /b 0
:failed
echo.
if /i not "%~1"=="--no-browser" pause
exit /b 1
