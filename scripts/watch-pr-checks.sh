#!/usr/bin/env bash
set -euo pipefail

# Wait until GitHub registers check runs for a newly created/updated PR before calling --watch.
TIMEOUT_SECS="${PR_CHECKS_WAIT_TIMEOUT_SECS:-60}"
DEADLINE=$(( $(date +%s) + TIMEOUT_SECS ))

while true; do
    if gh pr checks "$@" --json name -q '.[0].name' 2>/dev/null | grep -q .; then
        break
    fi
    if [ "$(date +%s)" -ge "$DEADLINE" ]; then
        echo "Timed out after ${TIMEOUT_SECS}s waiting for PR checks to register." >&2
        exit 1
    fi
    sleep 2
done

exec gh pr checks "$@" --watch
