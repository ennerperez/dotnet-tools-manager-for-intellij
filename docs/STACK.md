# Stack

## Product

- JetBrains Rider plugin on the IntelliJ Platform.
- Java implementation using Swing and IntelliJ Platform APIs.
- Target Rider baseline: 2023.1, build 231.
- Java bytecode target: 17.

## Build

- Gradle 8.14.4 through the checked-in wrapper.
- Gradle IntelliJ Plugin 1.17.4, required for the Rider 2023.1 target.
- Plugin packaging task: `buildPlugin`.
- Source formatting checks use Spotless with ktfmt and whitespace rules.
- GitVersion configuration: `GitVersion.yml`; Gradle reads the GitVersion semantic version environment variables.
- GitHub Actions workflows calculate versions, check formatting, run the Rider smoke matrix, build the plugin, and publish releases.

## Runtime integrations

- Local tool operations use the .NET CLI and the opened `dotnet-tools.json` manifest.
- Package discovery and version lookup use NuGet.org V3 endpoints.
- IntelliJ Platform Gson classes parse JSON responses and manifests.

## Compatibility and smoke checks

- Plugin metadata sets `since-build` to `231` and leaves `until-build` unset.
- Smoke checks launch Rider in separate Gradle sandboxes for 2023.1, 2024.1, 2025.1, and 2026.1.
- Smoke checks verify plugin loading and opening a `dotnet-tools.json` fixture.
