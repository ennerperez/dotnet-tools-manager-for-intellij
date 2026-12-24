# Dotnet Tools Manager

<p>
  <img src="src/main/resources/icons/dotnet-tools-manager.svg" alt="Dotnet Tools Manager icon" width="48" height="48">
</p>

[![Release](https://img.shields.io/github/v/release/ennerperez/dotnet-tools-manager-for-intellij?label=release)](https://github.com/ennerperez/dotnet-tools-manager-for-intellij/releases/latest)
[![Version](https://img.shields.io/github/v/tag/ennerperez/dotnet-tools-manager-for-intellij?label=version)](https://github.com/ennerperez/dotnet-tools-manager-for-intellij/tags)

JetBrains Rider 2023.3+ plugin for managing local .NET tools declared in `dotnet-tools.json`.

## Features

- Opens the regular JSON editor and shows the `.NET Tools` tool window when a file named `dotnet-tools.json` is selected.
- Lists package IDs and manifest versions.
- Searches NuGet.org while typing and ranks exact, prefix, and partial package ID matches. The best match starts selected.
- Adds the selected .NET tool package at the version returned by NuGet.org.
- Shows stable NuGet.org versions for the selected tool and updates to the chosen version.
- Removes a selected tool from the local manifest.
- Saves editor changes before running the .NET CLI and reloads the manifest after successful changes.

The plugin manages local tools in the opened manifest. It requires the .NET SDK and access to the package sources configured for that SDK.

## Build

Requires JDK 25 or newer and Gradle 9.9.4. The IntelliJ Platform Gradle Plugin 2.x builds against Rider 2026.3.2 by default. Plugin bytecode targets Java 17. Build the plugin ZIP with:

```powershell
./gradlew.bat buildPlugin
```

The archive is written to `build/distributions/`.

To launch Rider with the plugin during development:

```powershell
./gradlew.bat runIde
```

Marketplace compatibility starts at Rider 2023.3 (build 233) and has no upper bound. Rider 2023.1 and 2023.2 are no longer supported.

## GitVersion

`GitVersion.yml` selects the GitFlow workflow. Gradle uses the plugin version from `-PpluginVersion`, then `GitVersion_SemVer`, then `GITVERSION_SEMVER`. It falls back to `0.1.0` when none is set.

GitVersion can publish `GitVersion_SemVer` to supported build servers with its build-server output. Gradle uses that value for the plugin version and ZIP name.

## Automation

See [WORKFLOW.md](docs/WORKFLOW.md) for pull request checks, smoke test matrix, and release pipelines.

## Isolated Rider smoke matrix

Each OS script launches isolated Rider sandboxes for Rider 2023.3, 2024.3, 2025.3, and 2026.3.2. It checks that the plugin loads and opens a `dotnet-tools.json` fixture:

```powershell
pwsh -File .\tests\run-rider-smoke-windows.ps1
```

```sh
bash tests/run-rider-smoke-linux.sh
```

```sh
bash tests/run-rider-smoke-macos.sh
```

## Manual Rider launch

Use the manual launcher to build the plugin, download the requested Rider version, and open a project in a fresh sandbox. Rider stays open for manual inspection. The default Rider version is 2026.3.2. If no project path is given, the launcher creates a sample `dotnet-tools.json` manifest.

```powershell
pwsh -File .\tests\run-rider-manual-windows.ps1 -RiderVersion 2026.3.2
```

```sh
bash tests/run-rider-manual-linux.sh 2026.3.2
```

```sh
bash tests/run-rider-manual-macos.sh 2026.3.2
```

Pass a project path after the Rider version on Linux and macOS. On Windows, pass `-ProjectPath`:

```powershell
pwsh -File .\tests\run-rider-manual-windows.ps1 -RiderVersion 2024.3 -ProjectPath .\path\to\project
```

```sh
bash tests/run-rider-manual-linux.sh 2024.3 path/to/project
bash tests/run-rider-manual-macos.sh 2024.3 path/to/project
```

The launchers require JDK 25 or newer. Close Rider to stop the launcher.
