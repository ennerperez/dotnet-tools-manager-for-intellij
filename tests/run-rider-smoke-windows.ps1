[CmdletBinding()]
param(
    [string[]]$RiderVersions = @("2023.3", "2024.3", "2025.3", "2026.3.2"),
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
    $jdk25 = Get-ChildItem "C:\Program Files\Eclipse Adoptium" -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -like "jdk-25*" } |
        Sort-Object Name -Descending |
        Select-Object -First 1

    if (-not $jdk25) {
        throw "JDK 25 was not found. Set JAVA_HOME to JDK 25 before running this script."
    }

    $env:JAVA_HOME = $jdk25.FullName
}

$javaVersionOutput = (& (Join-Path $env:JAVA_HOME "bin\java.exe") -version 2>&1 | Out-String)
if ($javaVersionOutput -notmatch 'version "(?:1\.)?(\d+)') {
    throw "Could not read the JDK version from JAVA_HOME: $env:JAVA_HOME"
}
if ([int]$Matches[1] -lt 25) {
    throw "JDK 25 or newer is required. JAVA_HOME points to Java $($Matches[1])."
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

    $processIds = @(Get-IdeProcessTree -RootProcessIds $RootProcessIds | ForEach-Object {
        [int]$_.ProcessId
    } | Where-Object { $_ -ne $PID } | Select-Object -Unique)
    foreach ($processId in $processIds) {
        try {
            $process = Get-Process -Id $processId -ErrorAction Stop
            if ($process.MainWindowHandle -ne [IntPtr]::Zero) {
                [void]$process.CloseMainWindow()
            }
        } catch {
            # Process may have exited during shutdown.
        }
    }

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        $remaining = @($processIds | ForEach-Object {
            Get-Process -Id $_ -ErrorAction SilentlyContinue
        })
        if ($remaining.Count -eq 0) { return }
        Start-Sleep -Seconds 1
    } while ((Get-Date) -lt $deadline)

    $remaining = @($processIds | ForEach-Object {
        Get-Process -Id $_ -ErrorAction SilentlyContinue
    })
    if ($remaining.Count -gt 0) {
        $remainingIds = @($remaining | ForEach-Object { $_.Id })
        Stop-Process -Id $remainingIds -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 2
        $stillRunning = @($remainingIds | ForEach-Object {
            Get-Process -Id $_ -ErrorAction SilentlyContinue
        })
        if ($stillRunning.Count -gt 0) {
            $stillRunningIds = @($stillRunning | ForEach-Object { $_.Id })
            throw "Rider process tree did not stop. Remaining process IDs: $($stillRunningIds -join ', ')"
        }
    }
}

$runId = Get-Date -Format "yyyyMMdd-HHmmss"
$results = [System.Collections.Generic.List[object]]::new()
$screenshotDirectory = Join-Path $buildDirectory "rider-smoke-screenshots\$runId"
New-Item -ItemType Directory -Force -Path $screenshotDirectory | Out-Null
Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.Windows.Forms
Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class RiderWindowCapture {
    [DllImport("user32.dll")]
    public static extern bool GetWindowRect(IntPtr window, out RiderWindowRect bounds);
    [DllImport("user32.dll")]
    public static extern bool PrintWindow(IntPtr window, IntPtr deviceContext, uint flags);
    [DllImport("user32.dll")]
    public static extern bool SetForegroundWindow(IntPtr window);
    [DllImport("user32.dll")]
    public static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")]
    public static extern void mouse_event(int flags, int dx, int dy, int data, UIntPtr extraInfo);
}
public struct RiderWindowRect {
    public int Left;
    public int Top;
    public int Right;
    public int Bottom;
}
'@

function Approve-UntrustedProject {
    param([int]$RootProcessId)

    $untrustedWindow = @(Get-IdeProcessTree -RootProcessIds @($RootProcessId) | ForEach-Object {
        Get-Process -Id ([int]$_.ProcessId) -ErrorAction SilentlyContinue
    } | Where-Object { $_.MainWindowTitle -like "Untrusted Directory*" }) | Select-Object -First 1
    if (-not $untrustedWindow) { return }

    [void][RiderWindowCapture]::SetForegroundWindow($untrustedWindow.MainWindowHandle)
    $bounds = [RiderWindowRect]::new()
    if ([RiderWindowCapture]::GetWindowRect($untrustedWindow.MainWindowHandle, [ref]$bounds)) {
        $x = $bounds.Left + [int](($bounds.Right - $bounds.Left) * 0.71)
        $y = $bounds.Top + [int](($bounds.Bottom - $bounds.Top) * 0.89)
        [void][RiderWindowCapture]::SetCursorPos($x, $y)
        [RiderWindowCapture]::mouse_event(2, 0, 0, 0, [UIntPtr]::Zero)
        [RiderWindowCapture]::mouse_event(4, 0, 0, 0, [UIntPtr]::Zero)
    }
}

function Select-ManifestEditor {
    param([int]$RootProcessId)

    $riderWindow = @(Get-IdeProcessTree -RootProcessIds @($RootProcessId) | ForEach-Object {
        Get-Process -Id ([int]$_.ProcessId) -ErrorAction SilentlyContinue
    } | Where-Object {
        $_.MainWindowHandle -ne [IntPtr]::Zero -and
            $_.MainWindowTitle -like "*rider-smoke-fixture*" -and
            $_.MainWindowTitle -notlike "Untrusted Directory*"
    }) | Select-Object -First 1
    if (-not $riderWindow) { return $false }

    $bounds = [RiderWindowRect]::new()
    if (-not [RiderWindowCapture]::GetWindowRect($riderWindow.MainWindowHandle, [ref]$bounds)) {
        return $false
    }

    [void][RiderWindowCapture]::SetForegroundWindow($riderWindow.MainWindowHandle)
    $x = $bounds.Left + [int](($bounds.Right - $bounds.Left) * 0.34)
    $y = $bounds.Top + [int](($bounds.Bottom - $bounds.Top) * 0.075)
    [void][RiderWindowCapture]::SetCursorPos($x, $y)
    [RiderWindowCapture]::mouse_event(2, 0, 0, 0, [UIntPtr]::Zero)
    [RiderWindowCapture]::mouse_event(4, 0, 0, 0, [UIntPtr]::Zero)
    return $true
}

function Save-RiderScreenshot {
    param(
        [string]$Path,
        [int]$RootProcessId
    )

    $riderProcess = @(Get-IdeProcessTree -RootProcessIds @($RootProcessId) | ForEach-Object {
        Get-Process -Id ([int]$_.ProcessId) -ErrorAction SilentlyContinue
    } | Where-Object { $_.MainWindowHandle -ne [IntPtr]::Zero }) | Select-Object -First 1
    if (-not $riderProcess) {
        throw "Could not find the Rider window for the dotnet-tools.json fixture."
    }

    $bounds = [RiderWindowRect]::new()
    if (-not [RiderWindowCapture]::GetWindowRect($riderProcess.MainWindowHandle, [ref]$bounds)) {
        throw "Could not read the Rider window bounds."
    }
    $bitmap = [System.Drawing.Bitmap]::new($bounds.Right - $bounds.Left, $bounds.Bottom - $bounds.Top)
    try {
        $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
        try {
            $deviceContext = $graphics.GetHdc()
            try {
                if (-not [RiderWindowCapture]::PrintWindow($riderProcess.MainWindowHandle, $deviceContext, 2)) {
                    throw "Could not capture the Rider window."
                }
            } finally {
                $graphics.ReleaseHdc($deviceContext)
            }
        } finally {
            $graphics.Dispose()
        }
        $bitmap.Save($Path, [System.Drawing.Imaging.ImageFormat]::Png)
    } finally {
        $bitmap.Dispose()
    }
}

function Read-RiderLog {
    param([string]$Path)

    $stream = [System.IO.FileStream]::new(
        $Path,
        [System.IO.FileMode]::Open,
        [System.IO.FileAccess]::Read,
        [System.IO.FileShare]::ReadWrite -bor [System.IO.FileShare]::Delete
    )
    try {
        $reader = [System.IO.StreamReader]::new($stream)
        try {
            return $reader.ReadToEnd()
        } finally {
            $reader.Dispose()
        }
    } finally {
        $stream.Dispose()
    }
}

foreach ($version in $RiderVersions) {
    $sandboxDirectory = Join-Path $buildDirectory "rider-smoke-sandboxes\$version\$runId"
    $versionLogDirectory = Join-Path $buildDirectory "rider-smoke-logs\$runId"
    New-Item -ItemType Directory -Force -Path $versionLogDirectory | Out-Null
    $standardOutputPath = Join-Path $versionLogDirectory "rider-$version.stdout.log"
    $standardErrorPath = Join-Path $versionLogDirectory "rider-$version.stderr.log"
    $ideaLogPath = Join-Path $sandboxDirectory "dotnet-tools-manager\RD-$version\log_runIde\idea.log"
    $ideConfigOptions = Join-Path $sandboxDirectory "dotnet-tools-manager\RD-$version\config_runIde\options"
    New-Item -ItemType Directory -Force -Path $ideConfigOptions | Out-Null
    $trustedFixturePath = [System.Security.SecurityElement]::Escape($fixtureDirectory)
    $trustedPathsXml = @"
<application>
  <component name="Trusted.Paths">
    <option name="TRUSTED_PROJECT_PATHS">
      <map>
        <entry key="$trustedFixturePath" value="true" />
      </map>
    </option>
  </component>
  <component name="Trusted.Paths.Settings">
    <option name="TRUSTED_PATHS">
      <list>
        <option value="$trustedFixturePath" />
      </list>
    </option>
  </component>
</application>
"@
    [System.IO.File]::WriteAllText(
        (Join-Path $ideConfigOptions "trusted-paths.xml"),
        $trustedPathsXml,
        [System.Text.UTF8Encoding]::new($false)
    )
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
        -WindowStyle Normal `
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
                $logContent = Read-RiderLog -Path $ideaLogPath
                $pluginLoaded = $logContent -match "Loaded custom plugins:.*Dotnet Tools Manager"
                $manifestOpened = $logContent -match "Finished registering document file, dotnet-tools\.json|Scheduling indexing of dotnet-tools\.json"
                if ($logContent -match '(?i)SEVERE.*(Dotnet Tools Manager|ToolManagerToolWindowFactory)|NoClassDefFoundError: icons/RiderIcons|Plugin to blame: Dotnet Tools Manager') {
                    throw "Rider $version reported a plugin startup error in $ideaLogPath"
                }
                Approve-UntrustedProject -RootProcessId $gradleProcess.Id
                [void](Select-ManifestEditor -RootProcessId $gradleProcess.Id)
                $manifestOpened = [bool]@(Get-IdeProcessTree -RootProcessIds @($gradleProcess.Id) | ForEach-Object {
                    Get-Process -Id ([int]$_.ProcessId) -ErrorAction SilentlyContinue
                } | Where-Object { $_.MainWindowTitle -like "*dotnet-tools.json" }).Count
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

        $screenshotPath = Join-Path $screenshotDirectory "rider-$version.png"
        Start-Sleep -Seconds 5
        $finalLogContent = Read-RiderLog -Path $ideaLogPath
        if ($finalLogContent -match '(?i)Plugin to blame: Dotnet Tools Manager|NoClassDefFoundError: icons/RiderIcons|SEVERE.*ToolManagerToolWindowFactory') {
            throw "Rider $version reported a plugin startup error in $ideaLogPath"
        }
        [void](Select-ManifestEditor -RootProcessId $gradleProcess.Id)
        Start-Sleep -Seconds 2
        Save-RiderScreenshot -Path $screenshotPath -RootProcessId $gradleProcess.Id
        Write-Host "Rider $version passed: plugin loaded and dotnet-tools.json opened. Screenshot: $screenshotPath"
        $results.Add([pscustomobject]@{
            RiderVersion = $version
            Result = "Passed"
            PluginLoaded = $pluginLoaded
            ManifestOpened = $manifestOpened
            Sandbox = $sandboxDirectory
            Log = $ideaLogPath
            Screenshot = $screenshotPath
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
