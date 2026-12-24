# Stack

## Product

- JetBrains Rider plugin on the IntelliJ Platform.
- Java implementation using Swing and IntelliJ Platform APIs.
- Target Rider baseline: 2023.3, build 233.
- Java bytecode target: 17.

## Build

- JDK 25 or newer for Gradle and IDE platform compilation.
- Gradle 9.9.4 through the checked-in wrapper.
- IntelliJ Platform Gradle Plugin 2.20.1.
- Rider 2026.3.2 is the default build target; the compatibility floor is build 233.
- Plugin packaging task: `buildPlugin`.
- Source formatting checks use Spotless with ktfmt and whitespace rules.
- GitVersion configuration: `GitVersion.yml`; Gradle reads the GitVersion semantic version environment variables.
- GitHub Actions workflows calculate versions, check formatting, run the Rider smoke matrix, build the plugin, and publish releases.

## Runtime integrations

- Local tool operations use the .NET CLI and the opened `dotnet-tools.json` manifest.
- Package discovery and version lookup use NuGet.org V3 endpoints.
- IntelliJ Platform Gson classes parse JSON responses and manifests.

## Compatibility and smoke checks

- Plugin metadata depends on `com.intellij.modules.rider`, sets `since-build` to `233`, and leaves `until-build` unset.
- Smoke checks launch Rider in separate Gradle sandboxes for 2023.3, 2024.3, 2025.3, and 2026.3.2.
- Smoke checks verify plugin loading and opening a `dotnet-tools.json` fixture.
- The tool window uses Rider's NuGet tool window icon across the supported releases.
