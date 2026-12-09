# STEP 1 setup for Windows: install tools, download models, start the server.
# Run from the folder that contains this repository (or an empty work folder):
#   powershell -ExecutionPolicy Bypass -File scripts\setup_windows.ps1
# Safe to run again: steps that are already done are skipped.

$ErrorActionPreference = "Stop"
$Branch = "ccr-8eaa5a0c-znnulk"
$Repo = "https://github.com/ehho58/PROJECT.git"
$Model = "gemma3:4b"

function Step($msg) { Write-Host "`n=== $msg ===" -ForegroundColor Cyan }
function Have($cmd) { [bool](Get-Command $cmd -ErrorAction SilentlyContinue) }
function Refresh-Path {
    $env:Path = [Environment]::GetEnvironmentVariable("Path", "Machine") + ";" +
                [Environment]::GetEnvironmentVariable("Path", "User")
}
function Winget-Install($id) {
    winget install --id $id -e --accept-source-agreements --accept-package-agreements
    Refresh-Path
}

Step "1/7 GPU"
if (Have "nvidia-smi") {
    nvidia-smi --query-gpu=name,driver_version,memory.total --format=csv
} else {
    Write-Warning "nvidia-smi not found. Install the latest NVIDIA driver first (RTX 50 series needs a recent one)."
}

Step "2/7 Git / Python / Ollama"
if (-not (Have "winget")) { throw "winget not found. Install 'App Installer' from Microsoft Store." }
if (-not (Have "git"))    { Winget-Install "Git.Git" }
if (-not (Have "py") -and -not (Have "python")) { Winget-Install "Python.Python.3.12" }
if (-not (Have "ollama")) { Winget-Install "Ollama.Ollama" }

Step "3/7 Source code"
if (-not (Test-Path "robot_ai")) {
    if (Test-Path "PROJECT\robot_ai") {
        Set-Location PROJECT
    } else {
        git clone --branch $Branch $Repo PROJECT
        Set-Location PROJECT
    }
}
git fetch origin $Branch
git checkout $Branch
git pull --ff-only origin $Branch

Step "4/7 Python packages"
if (-not (Test-Path ".venv")) {
    if (Have "py") { py -3 -m venv .venv } else { python -m venv .venv }
}
$Py = ".\.venv\Scripts\python.exe"
& $Py -m pip install --upgrade pip
& $Py -m pip install -r requirements.txt
& $Py -m pip install nvidia-cublas-cu12 "nvidia-cudnn-cu12==9.*"
if (-not (Test-Path "config.toml")) { Copy-Item config.example.toml config.toml }

Step "5/7 Ollama model ($Model)"
[Environment]::SetEnvironmentVariable("OLLAMA_FLASH_ATTENTION", "1", "User")
[Environment]::SetEnvironmentVariable("OLLAMA_KV_CACHE_TYPE", "q8_0", "User")
$env:OLLAMA_FLASH_ATTENTION = "1"; $env:OLLAMA_KV_CACHE_TYPE = "q8_0"
try { Invoke-RestMethod http://127.0.0.1:11434/api/tags -TimeoutSec 3 | Out-Null }
catch {
    Start-Process ollama -ArgumentList "serve" -WindowStyle Hidden
    Start-Sleep -Seconds 5
}
ollama pull $Model

Step "6/7 VOICEVOX"
try {
    $v = Invoke-RestMethod http://127.0.0.1:50021/version -TimeoutSec 3
    Write-Host "VOICEVOX is running: $v"
} catch {
    Write-Warning "VOICEVOX is not running. Install the CPU version and start it:"
    Write-Warning "  https://voicevox.hiroshiba.jp/   (without it, the phone's own voice is used)"
    Start-Process "https://voicevox.hiroshiba.jp/"
}

Step "7/7 Firewall (port 8443)"
$rule = Get-NetFirewallRule -DisplayName "robot-ai 8443" -ErrorAction SilentlyContinue
if (-not $rule) {
    $isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole(
        [Security.Principal.WindowsBuiltInRole]::Administrator)
    if ($isAdmin) {
        New-NetFirewallRule -DisplayName "robot-ai 8443" -Direction Inbound -Protocol TCP -LocalPort 8443 -Profile Private -Action Allow | Out-Null
        Write-Host "Firewall rule added."
    } else {
        Write-Warning "Not admin: allow 'Private networks' when Windows asks after the server starts."
    }
}

Step "Start server (first start downloads the Whisper model, about 1.6GB)"
& $Py -m robot_ai.server
