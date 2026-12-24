#!/usr/bin/env bash
set -Eeuo pipefail

if (( $# > 0 )); then
    RIDER_VERSIONS=("$@")
else
    RIDER_VERSIONS=(2023.3 2024.3 2025.3 2026.3.2)
fi
STARTUP_TIMEOUT_SECONDS="${STARTUP_TIMEOUT_SECONDS:-300}"
SHUTDOWN_TIMEOUT_SECONDS="${SHUTDOWN_TIMEOUT_SECONDS:-45}"
SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPOSITORY_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
BUILD_DIRECTORY="$REPOSITORY_ROOT/build"
FIXTURE_DIRECTORY="$BUILD_DIRECTORY/rider-smoke-fixture"
FIXTURE_PATH="$FIXTURE_DIRECTORY/dotnet-tools.json"
RUN_ID="$(date -u +%Y%m%d-%H%M%S)"
RESULTS=()

if [[ ! -f "$REPOSITORY_ROOT/gradlew" ]]; then
    printf 'Gradle wrapper not found: %s\n' "$REPOSITORY_ROOT/gradlew" >&2
    exit 1
fi

if [[ -n "${JAVA_HOME:-}" ]]; then
    if [[ ! -x "$JAVA_HOME/bin/java" ]]; then
        printf 'JAVA_HOME does not contain an executable java: %s\n' "$JAVA_HOME" >&2
        exit 1
    fi
    export PATH="$JAVA_HOME/bin:$PATH"
fi

if ! command -v java >/dev/null 2>&1; then
    printf 'Java 25 or newer is required. Set JAVA_HOME or add java to PATH.\n' >&2
    exit 1
fi

java_version="$(java -version 2>&1 | sed -n '1s/.*version "\([0-9][0-9]*\).*".*/\1/p')"
if [[ -z "$java_version" || "$java_version" -lt 25 ]]; then
    printf 'Java 25 or newer is required. Detected: %s\n' "${java_version:-unknown}" >&2
    exit 1
fi

mkdir -p "$FIXTURE_DIRECTORY"
cat > "$FIXTURE_PATH" <<'JSON'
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
    local root_pid="$1"
    ps -eo pid=,ppid= | awk -v root="$root_pid" '
        { parent[$1] = $2; process[$1] = 1 }
        END {
            selected[root] = 1
            changed = 1
            while (changed) {
                changed = 0
                for (pid in process) {
                    if (selected[parent[pid]] && !selected[pid]) {
                        selected[pid] = 1
                        changed = 1
                    }
                }
            }
            for (pid in selected) print pid
        }
    '
}

stop_process_tree() {
    local root_pid="$1"
    local deadline=$((SECONDS + SHUTDOWN_TIMEOUT_SECONDS))
    local process_id
    local process_ids
    local processes_running

    process_ids="$(collect_process_tree "$root_pid" 2>/dev/null || true)"
    if [[ -n "$process_ids" ]]; then
        while IFS= read -r process_id; do
            [[ "$process_id" == "$root_pid" ]] || kill -TERM "$process_id" 2>/dev/null || true
        done <<< "$process_ids"
        kill -TERM "$root_pid" 2>/dev/null || true
    fi

    while (( SECONDS < deadline )); do
        processes_running=false
        while IFS= read -r process_id; do
            if kill -0 "$process_id" 2>/dev/null; then
                processes_running=true
                break
            fi
        done <<< "$process_ids"
        [[ "$processes_running" == true ]] || break
        sleep 1
    done

    processes_running=false
    while IFS= read -r process_id; do
        if kill -0 "$process_id" 2>/dev/null; then
            processes_running=true
            kill -KILL "$process_id" 2>/dev/null || true
        fi
    done <<< "$process_ids"
    if [[ "$processes_running" == true ]]; then
        printf 'Rider process tree did not stop cleanly (root PID %s).\n' "$root_pid" >&2
        return 1
    fi

    if kill -0 "$root_pid" 2>/dev/null; then
        if [[ -n "$process_ids" ]]; then
            while IFS= read -r process_id; do
                kill -KILL "$process_id" 2>/dev/null || true
            done <<< "$process_ids"
        fi
    fi
}

run_version() {
    local version="$1"
    local sandbox_directory="$BUILD_DIRECTORY/rider-smoke-sandboxes/$version/$RUN_ID"
    local log_directory="$BUILD_DIRECTORY/rider-smoke-logs/$RUN_ID"
    local stdout_path="$log_directory/rider-$version.stdout.log"
    local stderr_path="$log_directory/rider-$version.stderr.log"
    local idea_log_path="$sandbox_directory/system/log/idea.log"
    local deadline
    local plugin_loaded=false
    local manifest_opened=false
    local gradle_pid

    mkdir -p "$log_directory" "$(dirname -- "$sandbox_directory")"
    printf 'Starting isolated Rider %s on Linux...\n' "$version"

    (
        cd "$REPOSITORY_ROOT"
        gradle_arguments=(
            --no-daemon
            runIde
            "-PriderVersion=$version"
            "-PriderSandboxDir=$sandbox_directory"
            "--args=\"$FIXTURE_PATH\""
        )
        if [[ -z "${DISPLAY:-}" && -z "${WAYLAND_DISPLAY:-}" ]] && command -v xvfb-run >/dev/null 2>&1; then
            xvfb-run -a bash ./gradlew "${gradle_arguments[@]}"
        else
            bash ./gradlew "${gradle_arguments[@]}"
        fi
    ) > "$stdout_path" 2> "$stderr_path" &
    gradle_pid=$!

    cleanup_current() {
        stop_process_tree "$gradle_pid"
    }
    trap cleanup_current RETURN

    deadline=$((SECONDS + STARTUP_TIMEOUT_SECONDS))
    while (( SECONDS < deadline )); do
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

        if ! kill -0 "$gradle_pid" 2>/dev/null; then
            printf 'Gradle exited before Rider passed the smoke check. See %s and %s.\n' \
                "$stdout_path" "$stderr_path" >&2
            return 1
        fi
        sleep 1
    done

    if [[ "$plugin_loaded" != true || "$manifest_opened" != true ]]; then
        printf 'Rider %s smoke check timed out. Plugin loaded: %s; manifest opened: %s.\n' \
            "$version" "$plugin_loaded" "$manifest_opened" >&2
        if [[ -f "$idea_log_path" ]]; then tail -n 40 "$idea_log_path" >&2; fi
        return 1
    fi

    printf 'Rider %s passed: plugin loaded and dotnet-tools.json opened.\n' "$version"
    RESULTS+=("$version: passed; sandbox=$sandbox_directory; log=$idea_log_path")
    trap - RETURN
    cleanup_current
}

for version in "${RIDER_VERSIONS[@]}"; do
    run_version "$version"
done

printf '\nIsolated Rider smoke results:\n'
printf '  %s\n' "${RESULTS[@]}"
printf 'Logs: %s/rider-smoke-logs/%s\n' "$BUILD_DIRECTORY" "$RUN_ID"
