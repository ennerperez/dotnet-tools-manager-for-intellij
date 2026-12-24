# Project Workflow

## Pull requests

Opening or updating a pull request runs `.github/workflows/pull_request.yml`:

- `.github/workflows/format.yml` checks source formatting with `spotlessCheck`.
- `.github/workflows/unit-tests.yml` runs Gradle unit tests with `test`.
- Unit test HTML and XML reports upload as an artifact, including after failures.
- Rider smoke tests do not run on pull requests.

## Local Rider compatibility checks

Run the platform-specific smoke script to launch isolated Rider sandboxes for 2023.3, 2024.3, 2025.3, and 2026.3.2. Each run checks plugin loading and opening a `dotnet-tools.json` fixture.

- Windows: `tests/run-rider-smoke-windows.ps1`
- Linux: `tests/run-rider-smoke-linux.sh`
- macOS: `tests/run-rider-smoke-macos.sh`

These scripts require JDK 25 or newer. The repository does not currently run the Rider smoke matrix in GitHub Actions.

## Merge to `staging`

A push to `staging` runs `.github/workflows/ci.yml`:

1. GitVersion calculates a release candidate version with the `rc` prerelease label.
2. Gradle builds the plugin ZIP with that version.
3. The release job creates a `v<version>` tag on the triggering commit.
4. GitHub publishes a prerelease containing the ZIP under that tag.

## Merge to `main`

A push to `main` runs the same version, build, and release pipeline. GitVersion calculates a stable version, and GitHub publishes a regular release with a `v<version>` tag on the triggering commit.

The release pipeline does not run unit tests or Rider smoke tests. Tag pushes do not start another pipeline; `gh release create` creates the tag at the selected commit.

All workflows that invoke Gradle use `gradle/actions/setup-gradle@v6` to cache Gradle distributions, dependencies, and reusable build state across jobs.

## Trigger summary

| Event | Pipeline | Work |
| --- | --- | --- |
| Pull request opened or updated | Pull Request | Formatting check and unit tests |
| Local command | Rider Smoke Tests | Windows, Linux, and macOS smoke scripts |
| Push to `staging` | CI and Release | RC version, plugin build, prerelease tag and GitHub prerelease |
| Push to `main` | CI and Release | Stable version, plugin build, release tag and GitHub release |
| Push to any other branch or tag | None | No pipeline |
