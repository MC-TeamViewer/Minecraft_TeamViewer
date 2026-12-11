#!/usr/bin/env bash
set -euo pipefail

# Keep loopback available for the Gradle daemon and the local virtual display.
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
    exec sudo -E unshare --net bash -euc '
        ip link set lo up
        exec setpriv --reuid "$SUDO_UID" --regid "$SUDO_GID" --init-groups "$@"
    ' bash "$@"
fi

exec unshare --user --map-root-user --net bash -euc '
    ip link set lo up
    exec "$@"
' bash "$@"
