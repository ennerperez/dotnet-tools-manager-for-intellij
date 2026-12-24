#!/usr/bin/env bash
set -Eeuo pipefail

RIDER_VERSION="${1:-2026.3.2}"
PROJECT_PATH="${2:-}"

if [[ ! "$RIDER_VERSION" =~ ^[0-9]{4}\.[0-9]+(\.[0-9]+)?$ ]]; then
    printf 'Invalid Rider version: %s (expected YYYY.minor[.patch]).\n' "$RIDER_VERSION" >&2
    exit 2
fi

SCRIPT_DIRECTORY="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPOSITORY_ROOT="$(cd -- "$SCRIPT_DIRECTORY/.." && pwd)"
GRADLE_WRAPPER="$REPOSITORY_ROOT/gradlew"
BUILD_DIRECTORY="$REPOSITORY_ROOT/build"
RUN_ID="$(date -u +%Y%m%d-%H%M%S)"
SANDBOX_DIRECTORY="$BUILD_DIRECTORY/rider-manual-sandboxes/$RIDER_VERSION/$RUN_ID"
RUN_DIRECTORY="$BUILD_DIRECTORY/rider-manual-projects/$RIDER_VERSION/$RUN_ID"

if [[ ! -x "$GRADLE_WRAPPER" ]]; then
    printf 'Gradle wrapper missing or not executable: %s\n' "$GRADLE_WRAPPER" >&2
    exit 1
fi

if [[ -z "${JAVA_HOME:-}" ]]; then
    if [[ -x /usr/libexec/java_home ]]; then
        JAVA_HOME="$(/usr/libexec/java_home -v 25)"
    else
        printf 'Set JAVA_HOME to JDK 25 or newer before running this script.\n' >&2
        exit 1
    fi
fi

if [[ ! -x "$JAVA_HOME/bin/java" ]]; then
    printf 'Java executable missing under JAVA_HOME: %s\n' "$JAVA_HOME" >&2
    exit 1
fi

JAVA_VERSION="$("$JAVA_HOME/bin/java" -version 2>&1 | sed -n '1s/.*version "\([0-9][0-9]*\).*".*/\1/p')"
if [[ -z "$JAVA_VERSION" || "$JAVA_VERSION" -lt 25 ]]; then
    printf 'JDK 25 or newer is required. Detected: %s\n' "${JAVA_VERSION:-unknown}" >&2
    exit 1
fi
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

if [[ -z "$PROJECT_PATH" ]]; then
    mkdir -p "$RUN_DIRECTORY"
    PROJECT_PATH="$RUN_DIRECTORY/dotnet-tools.json"
    cat > "$PROJECT_PATH" <<'JSON'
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
JSON
elif [[ ! -e "$PROJECT_PATH" ]]; then
    printf 'Project path does not exist: %s\n' "$PROJECT_PATH" >&2
    exit 1
else
    PROJECT_PATH="$(cd -- "$(dirname -- "$PROJECT_PATH")" && pwd)/$(basename -- "$PROJECT_PATH")"
fi

mkdir -p "$SANDBOX_DIRECTORY"
printf 'Building plugin for Rider %s...\n' "$RIDER_VERSION"
(cd "$REPOSITORY_ROOT" && "$GRADLE_WRAPPER" --no-daemon "-PriderVersion=$RIDER_VERSION" buildPlugin)

printf 'Launching Rider %s with isolated sandbox: %s\n' "$RIDER_VERSION" "$SANDBOX_DIRECTORY"
printf 'Project: %s\nClose Rider to stop this launcher.\n' "$PROJECT_PATH"
cd "$REPOSITORY_ROOT"
exec "$GRADLE_WRAPPER" --no-daemon runIde \
    "-PriderVersion=$RIDER_VERSION" \
    "-PriderSandboxDir=$SANDBOX_DIRECTORY" \
    "--args=\"$PROJECT_PATH\""
