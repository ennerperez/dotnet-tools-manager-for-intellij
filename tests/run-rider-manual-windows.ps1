[CmdletBinding()]
param(
    [ValidatePattern('^\d{4}\.\d+(\.\d+)?$')]
    [string]$RiderVersion = "2026.3.2",
    [string]$ProjectPath
)

$ErrorActionPreference = "Stop"
$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$gradleWrapper = Join-Path $repositoryRoot "gradlew.bat"
$buildDirectory = Join-Path $repositoryRoot "build"
$runId = Get-Date -Format "yyyyMMdd-HHmmss"
$sandboxDirectory = Join-Path $buildDirectory "rider-manual-sandboxes\$RiderVersion\$runId"
$runDirectory = Join-Path $buildDirectory "rider-manual-projects\$RiderVersion\$runId"

if (-not (Test-Path -LiteralPath $gradleWrapper)) {
    throw "Gradle wrapper not found: $gradleWrapper"
}

function Get-JavaMajorVersion {
    param([string]$JavaHome)

    if ([string]::IsNullOrWhiteSpace($JavaHome)) { return 0 }
    $java = Join-Path $JavaHome "bin\java.exe"
    if (-not (Test-Path -LiteralPath $java)) { return 0 }
    $versionOutput = (& $java -version 2>&1 | Out-String)
    if ($versionOutput -match 'version "(?:1\.)?(\d+)') { return [int]$Matches[1] }
    return 0
}

if ((Get-JavaMajorVersion $env:JAVA_HOME) -lt 25) {
    $jdkRoots = @(
        "C:\Program Files\Eclipse Adoptium",
        "C:\Program Files\Microsoft",
        "C:\Program Files\Java"
    )
    $jdkCandidates = @()
    foreach ($root in $jdkRoots) {
        $jdkCandidates += Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -match '^(jdk|temurin)[-_]?2[1-9]|^(jdk|temurin)[-_]([3-9]\d)' }
    }
    $jdk = $jdkCandidates | Sort-Object FullName -Descending | Select-Object -First 1

    if (-not $jdk) {
        throw "JDK 25 or newer was not found. Set JAVA_HOME to a JDK 25 or newer installation."
    }
    $env:JAVA_HOME = $jdk.FullName
}

if ((Get-JavaMajorVersion $env:JAVA_HOME) -lt 25) {
    throw "JDK 25 or newer is required. JAVA_HOME points to: $env:JAVA_HOME"
}
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

if ([string]::IsNullOrWhiteSpace($ProjectPath)) {
    New-Item -ItemType Directory -Force -Path $runDirectory | Out-Null
    $ProjectPath = Join-Path $runDirectory "dotnet-tools.json"
    @'
{
  "version": 1,
  "isRoot": true,
  "tools": {
    "dotnet-ef": {
      "version": "9.0.0",
      "commands": ["dotnet-ef"]
    }
  }
}
'@ | Set-Content -LiteralPath $ProjectPath -Encoding utf8
} else {
    $ProjectPath = (Resolve-Path -LiteralPath $ProjectPath).Path
}

New-Item -ItemType Directory -Force -Path $sandboxDirectory | Out-Null
Write-Host "Building plugin for Rider $RiderVersion..."
& $gradleWrapper --no-daemon "-PriderVersion=$RiderVersion" buildPlugin
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "Launching Rider $RiderVersion with isolated sandbox: $sandboxDirectory"
Write-Host "Project: $ProjectPath"
Write-Host "Close Rider to stop this launcher."
& $gradleWrapper --no-daemon runIde "-PriderVersion=$RiderVersion" "-PriderSandboxDir=$sandboxDirectory" "--args=`"$ProjectPath`""
exit $LASTEXITCODE
