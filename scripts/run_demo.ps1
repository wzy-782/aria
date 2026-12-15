<#
.SYNOPSIS
    Runs the offline terminal demo (fake mode, zero paid cloud calls) demonstrating
    "我们接下来干嘛？" -> grounded recommendation -> disagreement -> revised plan -> restart & save switch.
#>
[CmdletBinding()]
param(
    [switch]$Interactive
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

$VenvPython = Join-Path $RepoRoot ".venv\Scripts\python.exe"
if (-not (Test-Path $VenvPython)) {
    throw "Project .venv not found. Run .\scripts\setup.ps1 first."
}

$env:PYTHONPATH = (Join-Path $RepoRoot "backend")
$env:ARIA_MODE = "fake"

if ($Interactive) {
    & $VenvPython -m aria.main demo --mode fake --interactive
} else {
    & $VenvPython -m aria.main demo --mode fake
}
