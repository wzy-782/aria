<#
.SYNOPSIS
    Starts the local Aria Python backend bound strictly to loopback (127.0.0.1).
#>
[CmdletBinding()]
param(
    [ValidateSet("live", "fake")]
    [string]$Mode = "live",
    [int]$Port = 8765,
    [switch]$Foreground
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

$VenvPython = Join-Path $RepoRoot ".venv\Scripts\python.exe"
if (-not (Test-Path $VenvPython)) {
    throw "Project .venv not found. Run .\scripts\setup.ps1 first."
}

$RuntimeDir = Join-Path $RepoRoot ".aria_runtime"
if (-not (Test-Path $RuntimeDir)) {
    New-Item -ItemType Directory -Path $RuntimeDir | Out-Null
}

$PidFile = Join-Path $RuntimeDir "backend.pid"
if (Test-Path $PidFile) {
    $existingPid = Get-Content $PidFile -ErrorAction SilentlyContinue
    if ($existingPid -and (Get-Process -Id $existingPid -ErrorAction SilentlyContinue)) {
        Write-Host "[Aria] Backend is already running (PID $existingPid). Stop it first with .\scripts\stop_backend.ps1." -ForegroundColor Yellow
        exit 0
    }
    Remove-Item $PidFile -Force -ErrorAction SilentlyContinue
}

$env:ARIA_HOST = "127.0.0.1"
$env:ARIA_PORT = "$Port"
$env:ARIA_MODE = $Mode
$env:PYTHONPATH = (Join-Path $RepoRoot "backend")

if ($Mode -eq "live" -and -not $env:ARIA_LLM_API_KEY) {
    Write-Host "[Aria] Warning: ARIA_LLM_API_KEY is not set. Live turns will return an explicit missing_api_key error (no silent fake fallback)." -ForegroundColor Yellow
}

$ArgsList = @("-m", "aria.main", "serve", "--host", "127.0.0.1", "--port", "$Port", "--mode", $Mode)

if ($Foreground) {
    Write-Host "[Aria] Starting backend in foreground on http://127.0.0.1:$Port (mode=$Mode)..." -ForegroundColor Cyan
    & $VenvPython @ArgsList
    exit $LASTEXITCODE
}

$LogOut = Join-Path $RuntimeDir "backend.stdout.log"
$LogErr = Join-Path $RuntimeDir "backend.stderr.log"
$proc = Start-Process -FilePath $VenvPython -ArgumentList $ArgsList -WorkingDirectory $RepoRoot -PassThru -WindowStyle Hidden -RedirectStandardOutput $LogOut -RedirectStandardError $LogErr
Set-Content -Path $PidFile -Value $proc.Id -Encoding ASCII

Write-Host "[Aria] Started backend PID $($proc.Id) on http://127.0.0.1:$Port (mode=$Mode). Waiting for health..." -ForegroundColor Cyan
$healthy = $false
for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Milliseconds 300
    try {
        $resp = Invoke-RestMethod -Uri "http://127.0.0.1:$Port/v1/health" -TimeoutSec 2
        if ($resp.status -eq "ok") {
            $healthy = $true
            Write-Host "[Aria] Ready: schema=$($resp.schema_version), mode=$($resp.mode), mcp=$($resp.mcp_status)" -ForegroundColor Green
            break
        }
    } catch {
        # Still starting up
    }
}

if (-not $healthy) {
    Write-Host "[Aria] Backend did not pass health check in time. Check $LogErr" -ForegroundColor Red
    exit 1
}
