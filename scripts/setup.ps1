<#
.SYNOPSIS
    Project-local Windows 11 setup script for Aria Companion backend.
    Creates .venv, installs pinned dependencies, and prepares config.json without modifying global system settings.
#>
[CmdletBinding()]
param(
    [string]$PythonExe = "python"
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

Write-Host "[Aria] Checking Python 3.11+..." -ForegroundColor Cyan
$pyVersion = & $PythonExe -c "import sys; print(f'{sys.version_info.major}.{sys.version_info.minor}')"
$parts = $pyVersion.Split(".")
if ([int]$parts[0] -lt 3 -or ([int]$parts[0] -eq 3 -and [int]$parts[1] -lt 11)) {
    throw "Python 3.11+ is required. Found: $pyVersion"
}
Write-Host "[Aria] Using Python $pyVersion"

$VenvDir = Join-Path $RepoRoot ".venv"
if (-not (Test-Path $VenvDir)) {
    Write-Host "[Aria] Creating project-local virtual environment at .venv..."
    & $PythonExe -m venv $VenvDir
}

$VenvPython = Join-Path $VenvDir "Scripts\python.exe"
$VenvPip = Join-Path $VenvDir "Scripts\pip.exe"

Write-Host "[Aria] Installing pinned backend dependencies from requirements.lock..."
& $VenvPip install --upgrade pip
& $VenvPip install -r (Join-Path $RepoRoot "requirements.lock")

$ConfigPath = Join-Path $RepoRoot "config.json"
$ExampleConfig = Join-Path $RepoRoot "config.example.json"
if (-not (Test-Path $ConfigPath)) {
    Copy-Item $ExampleConfig $ConfigPath
    Write-Host "[Aria] Created local config.json from config.example.json."
}

$RuntimeDir = Join-Path $RepoRoot ".aria_runtime"
if (-not (Test-Path $RuntimeDir)) {
    New-Item -ItemType Directory -Path $RuntimeDir | Out-Null
}

Write-Host "[Aria] Checking Node.js (optional, needed only for McInsightMCP)..." -ForegroundColor Cyan
$nodeCmd = Get-Command node -ErrorAction SilentlyContinue
if ($nodeCmd) {
    $nodeVer = & node --version
    Write-Host "[Aria] Found Node.js $nodeVer (McInsightMCP requires >= v22.12)."
} else {
    Write-Host "[Aria] Node.js not found. Aria will fall back to built-in Minecraft snapshot inspection." -ForegroundColor Yellow
}

Write-Host ""
Write-Host "[Aria] Setup complete!" -ForegroundColor Green
Write-Host "Next steps:"
Write-Host "  1. Offline demo (no API key): .\scripts\run_demo.ps1"
Write-Host "  2. Live play: `$env:ARIA_LLM_API_KEY='your-key'; .\scripts\start_backend.ps1"
