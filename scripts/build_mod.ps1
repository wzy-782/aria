<#
.SYNOPSIS
    Builds the Aria NeoForge 1.21.1 mod JAR using the bundled Gradle wrapper and JDK 21.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$ModDir = Join-Path $RepoRoot "mod"
Set-Location $ModDir

Write-Host "[Aria] Running Gradle test and build (Java 21 required)..." -ForegroundColor Cyan
& .\gradlew.bat test build --no-daemon
if ($LASTEXITCODE -ne 0) {
    throw "Gradle build failed with exit code $LASTEXITCODE"
}

Write-Host "[Aria] Built mod artifacts under $ModDir\build\libs:" -ForegroundColor Green
Get-ChildItem (Join-Path $ModDir "build\libs") -Filter "*.jar" | Select-Object Name, Length, FullName
