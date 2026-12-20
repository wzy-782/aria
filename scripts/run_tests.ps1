<#
.SYNOPSIS
    Pure-Java Windows 11 PowerShell test & validation runner for Aria (zero paid cloud API calls).
.DESCRIPTION
    Runs:
      - Java 21 toolchain verification and JUnit 5 unit/integration tests (mod/gradlew.bat)
      - Optional distributable JAR build (-Build)
      - Optional isolated 22-mod GameTest fixture download (-DownloadGameTestMods, uses stdlib Python 3)
      - Optional headless Minecraft NeoForge 1.21.1 GameTestServer (-IncludeGameTest)
#>
[CmdletBinding()]
param(
    [switch]$IncludeGameTest,
    [switch]$DownloadGameTestMods,
    [switch]$Build
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

$ClearedEnvVars = @(
    "ARIA_W3_CONTINUITY_STRICT",
    "ARIA_LIVE_EVAL",
    "ARIA_LLM_API_KEY",
    "ARIA_UPDATE_GOLDENS",
    "ARIA_EXTERNAL_LIVE_SMOKE",
    "OPENAI_API_KEY",
    "DEEPSEEK_API_KEY"
)
$PreviousEnv = @{}

try {
    foreach ($Name in $ClearedEnvVars) {
        $Existing = Get-Item -Path "Env:$Name" -ErrorAction SilentlyContinue
        if ($null -ne $Existing) {
            $PreviousEnv[$Name] = $Existing.Value
            Remove-Item -Path "Env:$Name" -ErrorAction SilentlyContinue
        }
    }

    $GradleTasks = @("verifyJavaToolchain", "test")
    if ($Build) {
        $GradleTasks += "build"
    }

    Write-Host "=== [1/2] Java 21 / NeoForge 1.21.1 Unit & Integration Tests ===" -ForegroundColor Cyan
    Push-Location (Join-Path $RepoRoot "mod")
    try {
        & .\gradlew.bat @GradleTasks --no-daemon
        if ($LASTEXITCODE -ne 0) { throw "Gradle Java tests failed." }
    } finally {
        Pop-Location
    }

    if ($DownloadGameTestMods) {
        Write-Host "`n=== [1b] Downloading isolated NeoForge 1.21.1 GameTest mods (gitignored) ===" -ForegroundColor Cyan
        $PythonCmd = Get-Command python -ErrorAction SilentlyContinue
        if (-not $PythonCmd) {
            $PythonCmd = Get-Command py -ErrorAction SilentlyContinue
        }
        if (-not $PythonCmd) {
            throw "Python 3 is required only for -DownloadGameTestMods (scripts/setup_gametest_mods.py)."
        }
        & $PythonCmd.Source (Join-Path $RepoRoot "scripts\setup_gametest_mods.py")
        if ($LASTEXITCODE -ne 0) { throw "setup_gametest_mods.py failed." }
    }

    if ($IncludeGameTest) {
        Write-Host "`n=== [2/2] Real Minecraft NeoForge 1.21.1 GameTestServer ===" -ForegroundColor Cyan
        Push-Location (Join-Path $RepoRoot "mod")
        try {
            & .\gradlew.bat runGameTestServer --no-daemon
            if ($LASTEXITCODE -ne 0) { throw "NeoForge GameTestServer failed." }
        } finally {
            Pop-Location
        }
    }

    Write-Host "`n[Aria] Requested pure-Java test tiers passed (0 paid cloud API calls executed)." -ForegroundColor Green
} finally {
    foreach ($Name in $ClearedEnvVars) {
        if ($PreviousEnv.ContainsKey($Name)) {
            Set-Item -Path "Env:$Name" -Value $PreviousEnv[$Name]
        }
    }
}
