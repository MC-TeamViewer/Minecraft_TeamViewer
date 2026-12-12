#!/usr/bin/env bash
set -euo pipefail

# Keep loopback available for the Gradle daemon and the local virtual display.
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
    build_env=()
    while IFS= read -r name; do
        case "$name" in
            HOME|PATH|CI|CI_MATRIX|GITHUB_ACTIONS|GRADLE_USER_HOME|JAVA_HOME|JAVA_HOME_*)
                build_env+=("$name=${!name}")
                ;;
        esac
    done < <(compgen -e)
    exec sudo unshare --net bash -euc '
        ip link set lo up
        exec setpriv --reuid "$SUDO_UID" --regid "$SUDO_GID" --init-groups "$@"
    ' bash env "${build_env[@]}" "$@"
fi

exec unshare --user --map-root-user --net bash -euc '
    ip link set lo up
    exec "$@"
' bash "$@"
