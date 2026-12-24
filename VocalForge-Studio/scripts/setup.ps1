# Installs everything VocalForge needs inside its own folder. No administrator rights, no changes to Windows settings or PATH.
# Running it again repairs a damaged installation. Recordings, history and intact models are kept.
param([switch]$Minimal, [switch]$NoModels, [switch]$OpenVINO)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
$Root = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $Root

$UvVersion = '0.11.32'
$UvHash = 'acfde570451cfdb8689fa159a138ee805ba4e241c466432750302c86254b0984'
$PythonVersion = '3.12.13'
$OpenVinoVersion = '2026.5.1'
$Runtime = Join-Path $Root '.runtime'
$Uv = Join-Path $Runtime 'uv.exe'
$Python = Join-Path $Root '.venv\Scripts\python.exe'

function Step($text) { Write-Host ''; Write-Host "== $text" -ForegroundColor Cyan }
function Stop-Setup($text) { Write-Host ''; Write-Host "SETUP STOPPED: $text" -ForegroundColor Red; exit 1 }
function Run($what, $exe, [string[]]$arguments) {
    # uv writes its progress to the error stream; that must not count as a failure.
    $ErrorActionPreference = 'Continue'
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { Stop-Setup "$what failed. Check the internet connection and the message above, then run SETUP.bat again." }
}

Step 'Checking this computer'
if (-not [Environment]::Is64BitOperatingSystem) { Stop-Setup 'VocalForge needs 64-bit Windows.' }
if ([Environment]::OSVersion.Version.Build -lt 17763) { Stop-Setup 'VocalForge needs Windows 10 (version 1809) or Windows 11.' }
foreach ($needed in 'backend\requirements.txt', 'frontend\out\index.html', 'scripts\setup_app.py') {
    if (-not (Test-Path -LiteralPath (Join-Path $Root $needed))) { Stop-Setup "$needed is missing. Extract the whole ZIP file to a normal folder first, then run SETUP.bat from there." }
}
if ($Root.Length -gt 90) { Stop-Setup "The folder path is too long ($($Root.Length) characters): $Root`nMove VocalForge to a short path such as C:\VocalForge." }
if ($Root -match 'OneDrive') { Write-Host 'Note: this folder is synchronised by OneDrive. A folder outside OneDrive, such as C:\VocalForge, is faster.' -ForegroundColor Yellow }
try { $probe = Join-Path $Root '.write-test'; [IO.File]::WriteAllText($probe, 'x'); Remove-Item -LiteralPath $probe } catch { Stop-Setup "This folder is read-only: $Root. Move VocalForge to a folder of your own." }
$free = [math]::Round((New-Object IO.DriveInfo ([IO.Path]::GetPathRoot($Root))).AvailableFreeSpace / 1GB, 1)
$required = if ($NoModels) { 2 } else { 4 }
if ($free -lt $required -and -not (Test-Path -LiteralPath $Python)) { Stop-Setup "$required GB of free disk space are needed, and only $free GB are free." }
Write-Host "Folder: $Root ($free GB free)"

if (Test-Path -LiteralPath (Join-Path $Root 'data\server.json')) {
    if (Test-Path -LiteralPath $Python) { $ErrorActionPreference = 'Continue'; & $Python (Join-Path $Root 'scripts\stop.py') --quiet; $ErrorActionPreference = 'Stop' }
}

Step 'Getting the installer tool (uv)'
New-Item -ItemType Directory -Force -Path $Runtime | Out-Null
$have = $false
if (Test-Path -LiteralPath $Uv) { try { $have = ((& $Uv --version) -match [regex]::Escape($UvVersion)) } catch { $have = $false } }
if (-not $have) {
    $zip = Join-Path $Runtime 'uv.zip'
    try { Invoke-WebRequest -UseBasicParsing -Uri "https://github.com/astral-sh/uv/releases/download/$UvVersion/uv-x86_64-pc-windows-msvc.zip" -OutFile $zip }
    catch { Stop-Setup "The download from github.com failed: $($_.Exception.Message)" }
    if ((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash -ne $UvHash) { Remove-Item -LiteralPath $zip; Stop-Setup 'The downloaded tool does not match its checksum. Run SETUP.bat again.' }
    Expand-Archive -LiteralPath $zip -DestinationPath $Runtime -Force
    Remove-Item -LiteralPath $zip
}
Write-Host "uv $UvVersion is ready."

$env:UV_PYTHON_INSTALL_DIR = Join-Path $Runtime 'python'
$env:UV_CACHE_DIR = Join-Path $Runtime 'cache'
$env:UV_PYTHON_PREFERENCE = 'only-managed'
$env:UV_PYTHON_INSTALL_REGISTRY = '0'
$env:UV_PYTHON_INSTALL_BIN = '0'
$env:UV_NO_CONFIG = '1'
Remove-Item Env:PYTHONHOME, Env:PYTHONPATH, Env:VIRTUAL_ENV, Env:CONDA_PREFIX -ErrorAction SilentlyContinue

Step "Installing Python $PythonVersion for VocalForge"
Run 'The Python installation' $Uv @('python', 'install', $PythonVersion)
Run 'Creating the environment' $Uv @('venv', '--clear', '--python', $PythonVersion, (Join-Path $Root '.venv'))

Step 'Installing the components'
Run 'Installing the components' $Uv @('pip', 'sync', '--python', $Python, '--require-hashes', (Join-Path $Root 'backend\requirements.txt'))
if ($OpenVINO) {
    # --no-deps leaves out openvino-telemetry, which would report usage to Google Analytics.
    Run 'Installing OpenVINO' $Uv @('pip', 'install', '--python', $Python, '--no-deps', "openvino==$OpenVinoVersion")
}
Remove-Item -LiteralPath $env:UV_CACHE_DIR -Recurse -Force -ErrorAction SilentlyContinue

$options = @((Join-Path $Root 'scripts\setup_app.py'))
if ($Minimal) { $options += '--minimal' }
if ($NoModels) { $options += '--no-models' }
$ErrorActionPreference = 'Continue'
& $Python @options
exit $LASTEXITCODE
