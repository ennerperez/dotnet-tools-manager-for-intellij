#!/usr/bin/env bash
set -euo pipefail

if (($#)); then
    rider_versions=("$@")
else
    rider_versions=(2023.3 2024.3 2025.3 2026.3.2)
fi

script_directory="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repository_root="$(cd "$script_directory/.." && pwd)"
gradle_wrapper="$repository_root/gradlew"
build_directory="$repository_root/build"
fixture_directory="$build_directory/rider-smoke-fixture"
fixture_path="$fixture_directory/dotnet-tools.json"
run_id="$(date '+%Y%m%d-%H%M%S')"
log_directory="$build_directory/rider-smoke-logs/$run_id"
startup_timeout_seconds="${STARTUP_TIMEOUT_SECONDS:-300}"
shutdown_timeout_seconds="${SHUTDOWN_TIMEOUT_SECONDS:-45}"
active_process_id=""

if [[ ! -f "$gradle_wrapper" ]]; then
    printf 'Gradle wrapper missing: %s\n' "$gradle_wrapper" >&2
    exit 1
fi

if [[ -z "${JAVA_HOME:-}" ]]; then
    if [[ -x /usr/libexec/java_home ]]; then
        JAVA_HOME="$(/usr/libexec/java_home -v 25)"
    else
        printf 'Set JAVA_HOME to JDK 25 before running this script.\n' >&2
        exit 1
    fi
fi

if [[ ! -x "$JAVA_HOME/bin/java" ]]; then
    printf 'Java executable missing under JAVA_HOME: %s\n' "$JAVA_HOME" >&2
    exit 1
fi

java_version="$("$JAVA_HOME/bin/java" -version 2>&1 | sed -n '1s/.*version "\([0-9][0-9]*\).*/\1/p')"
if [[ "$java_version" != 25 ]]; then
    printf 'JDK 25 is required. JAVA_HOME points to Java %s.\n' "${java_version:-unknown}" >&2
    exit 1
fi

export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

mkdir -p "$fixture_directory" "$log_directory"
cat > "$fixture_path" <<'JSON'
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

collect_process_tree() {
    local process_id="$1"
    local child_id
    local children

    process_ids+=("$process_id")
    children="$(pgrep -P "$process_id" 2>/dev/null || true)"
    while IFS= read -r child_id; do
        [[ -n "$child_id" ]] && collect_process_tree "$child_id"
    done <<< "$children"
}

stop_process_tree() {
    local root_process_id="$1"
    local timeout_seconds="$2"
    local process_id
    local deadline

    process_ids=()
    collect_process_tree "$root_process_id"
    for ((index=${#process_ids[@]} - 1; index >= 0; index--)); do
        kill -TERM "${process_ids[index]}" 2>/dev/null || true
    done

    deadline=$((SECONDS + timeout_seconds))
    while ((SECONDS < deadline)); do
        local remaining=0
        for process_id in "${process_ids[@]}"; do
            if kill -0 "$process_id" 2>/dev/null; then
                remaining=1
            fi
        done
        ((remaining == 0)) && return 0
        sleep 1
    done

    for process_id in "${process_ids[@]}"; do
        kill -KILL "$process_id" 2>/dev/null || true
    done
    printf 'Rider process tree did not stop cleanly.\n' >&2
    return 1
}

cleanup() {
    if [[ -n "$active_process_id" ]] && kill -0 "$active_process_id" 2>/dev/null; then
        stop_process_tree "$active_process_id" "$shutdown_timeout_seconds" || true
    fi
}
trap cleanup EXIT
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM

for rider_version in "${rider_versions[@]}"; do
    sandbox_directory="$build_directory/rider-smoke-sandboxes/$rider_version/$run_id"
    stdout_path="$log_directory/rider-$rider_version.stdout.log"
    stderr_path="$log_directory/rider-$rider_version.stderr.log"
    idea_log_path="$sandbox_directory/system/log/idea.log"

    printf 'Starting isolated Rider %s...\n' "$rider_version"
    (
        cd "$repository_root"
        exec bash "$gradle_wrapper" --no-daemon runIde \
            "-PriderVersion=$rider_version" \
            "-PriderSandboxDir=$sandbox_directory" \
            "--args=$fixture_path"
    ) > "$stdout_path" 2> "$stderr_path" &
    active_process_id=$!

    deadline=$((SECONDS + startup_timeout_seconds))
    plugin_loaded=false
    manifest_opened=false
    while ((SECONDS < deadline)); do
        if [[ -f "$idea_log_path" ]]; then
            if grep -Eqi 'Loaded custom plugins:.*Dotnet Tools Manager' "$idea_log_path"; then
                plugin_loaded=true
            fi
            if grep -Eqi 'Finished registering document file, dotnet-tools\.json' "$idea_log_path"; then
                manifest_opened=true
            fi
            if [[ "$plugin_loaded" == true && "$manifest_opened" == true ]]; then
                break
            fi
        fi
        if ! kill -0 "$active_process_id" 2>/dev/null; then
            break
        fi
        sleep 1
    done

    if [[ "$plugin_loaded" != true || "$manifest_opened" != true ]]; then
        printf 'Rider %s smoke check failed. Plugin loaded: %s; manifest opened: %s.\n' \
            "$rider_version" "$plugin_loaded" "$manifest_opened" >&2
        if [[ -f "$idea_log_path" ]]; then
            tail -n 40 "$idea_log_path" >&2
        else
            cat "$stderr_path" >&2
        fi
        exit 1
    fi

    printf 'Rider %s passed: plugin loaded and dotnet-tools.json opened.\n' "$rider_version"
    stop_process_tree "$active_process_id" "$shutdown_timeout_seconds"
    active_process_id=""
done

printf 'All isolated Rider smoke checks passed. Logs: %s\n' "$log_directory"
