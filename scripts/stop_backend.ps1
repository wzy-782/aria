<#
.SYNOPSIS
    Stops the locally running Aria Python backend cleanly.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$PidFile = Join-Path $RepoRoot ".aria_runtime\backend.pid"

if (-not (Test-Path $PidFile)) {
    Write-Host "[Aria] No backend PID file found (.aria_runtime\backend.pid)." -ForegroundColor Yellow
    exit 0
}

$backendPid = (Get-Content $PidFile -ErrorAction SilentlyContinue | Select-Object -First 1).Trim()
if ($backendPid) {
    $proc = Get-Process -Id $backendPid -ErrorAction SilentlyContinue
    if ($proc) {
        Write-Host "[Aria] Stopping backend PID $backendPid..." -ForegroundColor Cyan
        Stop-Process -Id $backendPid -Force
        Write-Host "[Aria] Backend stopped." -ForegroundColor Green
    } else {
        Write-Host "[Aria] Process $backendPid is no longer running." -ForegroundColor Yellow
    }
}

Remove-Item $PidFile -Force -ErrorAction SilentlyContinue
