# Shared helpers for Smart Tracker host scripts. Source it; do not execute.
# shellcheck shell=bash

ST_DEPLOY_DIR=${ST_DEPLOY_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}
ST_ENV_FILE=${SMARTTRACKER_ENV_FILE:-/etc/smarttracker/smarttracker.env}
ST_OVERRIDE_FILE=${SMARTTRACKER_OVERRIDE_FILE:-/etc/smarttracker/compose.override.yml}
ST_STATE_FILE=${SMARTTRACKER_STATE_DIR:-/var/lib/smarttracker}/release.state

# Reads one value from the env file without sourcing it.
st_env() {
    local line
    line=$(grep -E "^$1=" "$ST_ENV_FILE" 2>/dev/null | tail -n 1 || true)
    printf '%s' "${line#*=}"
}

# Compose with the currently released image tag (operational commands never change images).
st_compose() {
    local tag files=(-f "$ST_DEPLOY_DIR/compose.yml")
    tag=$(grep -E '^current=' "$ST_STATE_FILE" 2>/dev/null | tail -n 1 | cut -d= -f2- || true)
    if [ "$(st_env METTAX_PORTS_ENABLED)" = "true" ]; then files+=(-f "$ST_DEPLOY_DIR/compose.mettax.yml"); fi
    if [ -f "$ST_OVERRIDE_FILE" ]; then files+=(-f "$ST_OVERRIDE_FILE"); fi
    IMAGE_TAG=${tag:-${IMAGE_TAG:-unreleased}} docker compose --project-directory "$ST_DEPLOY_DIR" \
        --env-file "$ST_ENV_FILE" "${files[@]}" "$@"
}

st_log() { logger -t "${ST_TAG:-smarttracker}" -- "$*" 2>/dev/null || true; printf '%s %s\n' "$(date -u +%FT%TZ)" "$*"; }
