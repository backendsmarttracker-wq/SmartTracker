#!/usr/bin/env bash
# Gateway retention (D9): removes gateway positions and events older than GATEWAY_RETENTION_DAYS
# (default 30) from the smarttracker_traccar database in bounded batches, as the gateway's own role.
# Never removes a position that is a device's current position (tc_devices.positionid).
# Also prunes rotated gateway log files older than GATEWAY_LOG_DAYS (default 14).
set -Euo pipefail

DEPLOY_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
# shellcheck source=../lib.sh
. "$DEPLOY_DIR/lib.sh"
DAYS=${GATEWAY_RETENTION_DAYS:-30}
BATCH=${GATEWAY_RETENTION_BATCH:-10000}
BUDGET=${GATEWAY_RETENTION_SECONDS:-600}
LOG_DIR=${TRACCAR_LOG_DIR:-/var/log/smarttracker/traccar}
LOG_DAYS=${GATEWAY_LOG_DAYS:-14}
TAG=smarttracker-gateway-retention

note() { logger -t "$TAG" -- "$*"; printf '%s\n' "$*"; }
[[ "$DAYS" =~ ^[0-9]+$ ]] && [ "$DAYS" -ge 7 ] || { note "GATEWAY_RETENTION_DAYS must be >= 7"; exit 1; }

psql_gateway() {
    st_compose exec -T postgres psql -X -U smarttracker_traccar -d smarttracker_traccar -v ON_ERROR_STOP=1 -Atq -c "$1"
}

purge() {  # purge <label> <sql returning deleted row count>
    local label=$1 sql=$2 total=0 n start=$SECONDS
    while :; do
        n=$(psql_gateway "$sql") || { note "$label batch failed"; return 1; }
        total=$((total + n))
        [ "$n" -lt "$BATCH" ] && break
        [ $((SECONDS - start)) -ge "$BUDGET" ] && { note "$label paused at time budget"; break; }
    done
    note "$label: removed $total rows older than $DAYS days"
}

rc=0
purge events "WITH d AS (DELETE FROM tc_events WHERE id IN (SELECT id FROM tc_events WHERE eventtime < now() - interval '$DAYS days' LIMIT $BATCH) RETURNING 1) SELECT count(*) FROM d" || rc=1
purge positions "WITH d AS (DELETE FROM tc_positions p WHERE p.id IN (SELECT id FROM tc_positions WHERE fixtime < now() - interval '$DAYS days' AND NOT EXISTS (SELECT 1 FROM tc_devices dv WHERE dv.positionid = tc_positions.id) LIMIT $BATCH) RETURNING 1) SELECT count(*) FROM d" || rc=1

if [ -d "$LOG_DIR" ]; then
    find "$LOG_DIR" -maxdepth 1 -type f -name 'tracker-server.log.*' -mtime +"$LOG_DAYS" -delete
fi
exit $rc
