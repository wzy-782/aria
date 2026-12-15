<#
.SYNOPSIS
    Unified Windows 11 PowerShell test & validation runner for Aria (L1–L4, zero paid API calls).
.DESCRIPTION
    Runs:
      - L1/L2 Python unit, fidelity, and integration tests (backend/tests, qa/tests, qa/verification)
      - L1/L2 Java JUnit 5 tests (mod/gradlew.bat test)
      - Optional L3 real Minecraft NeoForge 1.21.1 GameTestServer (-IncludeGameTest)
      - L4 benchmark dataset validation, test suite, and offline dry-run report generation
      - Optional cross-process Java JAR <-> Python FastAPI loopback bridge round-trip (-IncludeBridgeE2E)
#>
[CmdletBinding()]
param(
    [switch]$IncludeGameTest,
    [switch]$DownloadGameTestMods,
    [switch]$IncludeBridgeE2E,
    [switch]$SkipJava,
    [string]$EvalOutDir = "reports/evaluation"
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

$VenvPython = Join-Path $RepoRoot ".venv\Scripts\python.exe"
$VenvPytest = Join-Path $RepoRoot ".venv\Scripts\pytest.exe"
if (-not (Test-Path $VenvPython)) {
    throw "Project .venv not found. Run .\scripts\setup.ps1 first."
}

$env:PYTHONPATH = "$(Join-Path $RepoRoot 'backend');$RepoRoot"
$env:ARIA_MODE = "fake"

Write-Host "=== [1/5] L1 & L2 Python Unit, Fidelity & Integration Tests ===" -ForegroundColor Cyan
& $VenvPytest -v backend/tests/
if ($LASTEXITCODE -ne 0) { throw "Backend/fidelity pytest failed." }

Write-Host "`n=== [2/5] QA Strict Black-Box Suite (Scenarios A-H) & Verifier Counterexamples ===" -ForegroundColor Cyan
& $VenvPython qa/run_qa.py --strict
if ($LASTEXITCODE -ne 0) { throw "QA strict suite failed." }
if (Test-Path (Join-Path $RepoRoot "qa\verification")) {
    & $VenvPytest -v qa/verification/
    if ($LASTEXITCODE -ne 0) { throw "Verifier counterexample suite failed." }
}

Write-Host "`n=== [3/5] L4 Evaluation Framework Tests, Dataset Validation & Offline Dry-Run ===" -ForegroundColor Cyan
& $VenvPytest -v eval/tests/
if ($LASTEXITCODE -ne 0) { throw "Eval framework pytest failed." }
& $VenvPython -m eval.cli validate
if ($LASTEXITCODE -ne 0) { throw "Eval dataset validation failed." }
& $VenvPython -m eval.cli dry-run --out-dir $EvalOutDir
if ($LASTEXITCODE -ne 0) { throw "Eval offline dry-run failed." }

if (-not $SkipJava) {
    Write-Host "`n=== [4/5] Java 21 / NeoForge 1.21.1 Unit & Fidelity Tests ===" -ForegroundColor Cyan
    Push-Location (Join-Path $RepoRoot "mod")
    try {
        & .\gradlew.bat verifyJavaToolchain test --no-daemon
        if ($LASTEXITCODE -ne 0) { throw "Gradle Java tests failed." }

        if ($IncludeGameTest) {
            if ($DownloadGameTestMods) {
                Write-Host "`n=== [4b] Downloading isolated NeoForge 1.21.1 GameTest mods (gitignored) ===" -ForegroundColor Cyan
                & $VenvPython (Join-Path $RepoRoot "scripts\setup_gametest_mods.py")
                if ($LASTEXITCODE -ne 0) { throw "setup_gametest_mods.py failed." }
            }
            Write-Host "`n=== [4c] L3 Real Minecraft NeoForge 1.21.1 GameTestServer ===" -ForegroundColor Cyan
            & .\gradlew.bat runGameTestServer --no-daemon
            if ($LASTEXITCODE -ne 0) { throw "NeoForge GameTestServer failed." }
        }
    } finally {
        Pop-Location
    }
}

if ($IncludeBridgeE2E) {
    Write-Host "`n=== [5/5] Cross-Process Java Mod JAR <-> Python FastAPI Loopback Bridge E2E ===" -ForegroundColor Cyan
    Push-Location (Join-Path $RepoRoot "mod")
    try {
        & .\gradlew.bat jar --no-daemon
        if ($LASTEXITCODE -ne 0) { throw "Gradle jar build failed." }
    } finally {
        Pop-Location
    }
    & $VenvPython scripts/verify_bridge_roundtrip.py
    if ($LASTEXITCODE -ne 0) { throw "Bridge round-trip verification failed." }
}

Write-Host "`n[Aria] All requested automated test tiers passed (0 paid cloud API calls executed)." -ForegroundColor Green
