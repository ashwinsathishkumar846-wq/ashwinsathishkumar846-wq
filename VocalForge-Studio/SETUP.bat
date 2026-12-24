@echo off
setlocal EnableExtensions DisableDelayedExpansion
title VocalForge Studio - Setup
rem "shift" below also moves %0, so the folder is remembered first.
set "HERE=%~dp0"
cd /d "%HERE%"
echo.
echo  VocalForge Studio - Setup
echo  Installs or repairs VocalForge in this folder. This takes a few minutes.
echo.
set "ARGS="
set "WAIT=1"
:next
if "%~1"=="" goto run
if /i "%~1"=="/minimal" set "ARGS=%ARGS% -Minimal"
if /i "%~1"=="/nomodels" set "ARGS=%ARGS% -NoModels"
if /i "%~1"=="/openvino" set "ARGS=%ARGS% -OpenVINO"
if /i "%~1"=="/nopause" set "WAIT="
shift
goto next
:run
if not exist "%HERE%scripts\setup.ps1" (
  echo  scripts\setup.ps1 is missing. Extract the whole ZIP file to a normal folder first.
  set "CODE=1"
  goto end
)
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%HERE%scripts\setup.ps1"%ARGS%
set "CODE=%ERRORLEVEL%"
echo.
if "%CODE%"=="0" (echo  Setup is complete. Start the app with START_VOCALFORGE.bat) else (echo  Setup did not finish. See the message above. You can run SETUP.bat again at any time.)
:end
if defined WAIT pause
exit /b %CODE%
