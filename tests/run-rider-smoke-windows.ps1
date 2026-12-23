[CmdletBinding()]
param(
    [string[]]$RiderVersions = @("2023.1", "2024.1", "2025.1", "2026.1"),
    [ValidateRange(60, 1800)]
    [int]$StartupTimeoutSeconds = 300,
    [ValidateRange(10, 180)]
    [int]$ShutdownTimeoutSeconds = 45
)

$ErrorActionPreference = "Stop"
$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$gradleWrapper = Join-Path $repositoryRoot "gradlew.bat"
$buildDirectory = Join-Path $repositoryRoot "build"
$fixtureDirectory = Join-Path $buildDirectory "rider-smoke-fixture"
$fixturePath = Join-Path $fixtureDirectory "dotnet-tools.json"

if (-not (Test-Path -LiteralPath $gradleWrapper)) {
    throw "Gradle wrapper not found: $gradleWrapper"
}

if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
    $jdk21 = Get-ChildItem "C:\Program Files\Eclipse Adoptium" -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -like "jdk-21*" } |
        Sort-Object Name -Descending |
        Select-Object -First 1

    if (-not $jdk21) {
        throw "JDK 21 was not found. Set JAVA_HOME to JDK 21 before running this script."
    }

    $env:JAVA_HOME = $jdk21.FullName
}

$env:Path = "$env:JAVA_HOME\bin;$env:Path"
New-Item -ItemType Directory -Force -Path $fixtureDirectory | Out-Null
$fixtureJson = @'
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
'@
[System.IO.File]::WriteAllText($fixturePath, $fixtureJson, [System.Text.UTF8Encoding]::new($false))

function Get-IdeProcessTree {
    param([int[]]$RootProcessIds)

    $allProcesses = @(Get-CimInstance Win32_Process)
    $processIds = [System.Collections.Generic.HashSet[int]]::new()
    foreach ($rootProcessId in $RootProcessIds) {
        [void]$processIds.Add($rootProcessId)
    }

    do {
        $addedProcess = $false
        foreach ($processInfo in $allProcesses) {
            if ($processIds.Contains([int]$processInfo.ParentProcessId) -and
                $processIds.Add([int]$processInfo.ProcessId)) {
                $addedProcess = $true
            }
        }
    } while ($addedProcess)

    return @($allProcesses | Where-Object { $processIds.Contains([int]$_.ProcessId) })
}

function Stop-IdeProcessTree {
    param(
        [int[]]$RootProcessIds,
        [int]$TimeoutSeconds
    )

    $processTree = @(Get-IdeProcessTree -RootProcessIds $RootProcessIds)
    foreach ($processInfo in $processTree) {
        try {
            $process = Get-Process -Id ([int]$processInfo.ProcessId) -ErrorAction Stop
            if ($process.MainWindowHandle -ne [IntPtr]::Zero) {
                [void]$process.CloseMainWindow()
            }
        } catch {
            # Process may have exited during shutdown.
        }
    }

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        $remaining = @(Get-IdeProcessTree -RootProcessIds $RootProcessIds | Where-Object {
            [int]$_.ProcessId -ne $PID
        })
        if ($remaining.Count -eq 0) { return }
        Start-Sleep -Seconds 1
    } while ((Get-Date) -lt $deadline)

    $remaining = @(Get-IdeProcessTree -RootProcessIds $RootProcessIds | Where-Object {
        [int]$_.ProcessId -ne $PID
    })
    if ($remaining.Count -gt 0) {
        $remainingIds = @($remaining | ForEach-Object { [int]$_.ProcessId })
        throw "Rider did not shut down cleanly. Remaining process IDs: $($remainingIds -join ', ')"
    }
}

$runId = Get-Date -Format "yyyyMMdd-HHmmss"
$results = [System.Collections.Generic.List[object]]::new()

foreach ($version in $RiderVersions) {
    $sandboxDirectory = Join-Path $buildDirectory "rider-smoke-sandboxes\$version\$runId"
    $versionLogDirectory = Join-Path $buildDirectory "rider-smoke-logs\$runId"
    New-Item -ItemType Directory -Force -Path $versionLogDirectory | Out-Null
    $standardOutputPath = Join-Path $versionLogDirectory "rider-$version.stdout.log"
    $standardErrorPath = Join-Path $versionLogDirectory "rider-$version.stderr.log"
    $ideaLogPath = Join-Path $sandboxDirectory "system\log\idea.log"
    $arguments = @(
        "--no-daemon",
        "runIde",
        "-PriderVersion=$version",
        "-PriderSandboxDir=$sandboxDirectory",
        "--args=$fixturePath"
    )

    Write-Host "Starting isolated Rider $version..."
    $gradleProcess = Start-Process -FilePath $gradleWrapper `
        -ArgumentList $arguments `
        -WorkingDirectory $repositoryRoot `
        -WindowStyle Hidden `
        -RedirectStandardOutput $standardOutputPath `
        -RedirectStandardError $standardErrorPath `
        -PassThru

    $startedAt = Get-Date
    $pluginLoaded = $false
    $manifestOpened = $false
    try {
        $deadline = $startedAt.AddSeconds($StartupTimeoutSeconds)
        while ((Get-Date) -lt $deadline) {
            if ($gradleProcess.HasExited -and -not (Test-Path -LiteralPath $ideaLogPath)) {
                $stderr = if (Test-Path -LiteralPath $standardErrorPath) {
                    Get-Content -LiteralPath $standardErrorPath -Raw
                } else {
                    ""
                }
                throw "Gradle exited before Rider wrote idea.log. $stderr"
            }

            if (Test-Path -LiteralPath $ideaLogPath) {
                $logContent = [System.IO.File]::ReadAllText($ideaLogPath)
                $pluginLoaded = $logContent -match "Loaded custom plugins:.*Dotnet Tools Manager"
                $manifestOpened = $logContent -match "Finished registering document file, dotnet-tools\.json"
                if ($pluginLoaded -and $manifestOpened) { break }
            }
            Start-Sleep -Seconds 1
        }

        if (-not $pluginLoaded -or -not $manifestOpened) {
            $logTail = if (Test-Path -LiteralPath $ideaLogPath) {
                (Get-Content -LiteralPath $ideaLogPath -Tail 40) -join [Environment]::NewLine
            } else {
                "idea.log was not created."
            }
            throw "Rider $version smoke check timed out. Plugin loaded: $pluginLoaded; manifest opened: $manifestOpened.`n$logTail"
        }

        Write-Host "Rider $version passed: plugin loaded and dotnet-tools.json opened."
        $results.Add([pscustomobject]@{
            RiderVersion = $version
            Result = "Passed"
            PluginLoaded = $pluginLoaded
            ManifestOpened = $manifestOpened
            Sandbox = $sandboxDirectory
            Log = $ideaLogPath
        })
    } finally {
        $processTree = @(Get-IdeProcessTree -RootProcessIds @($gradleProcess.Id))
        $processIds = @($processTree | ForEach-Object { [int]$_.ProcessId })
        if ($processIds.Count -gt 0) {
            Stop-IdeProcessTree -RootProcessIds $processIds -TimeoutSeconds $ShutdownTimeoutSeconds
        }
        if (-not $gradleProcess.HasExited) {
            $gradleProcess.Refresh()
            if (-not $gradleProcess.HasExited) {
                Stop-Process -Id $gradleProcess.Id -Force -ErrorAction SilentlyContinue
            }
        }
    }
}

$results | Format-Table -AutoSize
Write-Host "All isolated Rider smoke checks passed. Logs: $versionLogDirectory"
