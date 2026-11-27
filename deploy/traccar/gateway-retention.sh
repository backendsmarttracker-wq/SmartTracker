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
if [ "$(st_env TRACKPRO_GATEWAY_ENABLED)" = true ]; then
    # Source and application databases are separate. Transfer only bounded numeric inventory,
    # then prove each candidate was receipted (or predates enrolment) before source deletion.
    start=$SECONDS
    while :; do
        inventory=$(psql_gateway "SELECT p.id||','||p.deviceid||','||floor(extract(epoch FROM p.servertime))::bigint FROM tc_positions p WHERE p.fixtime<now()-interval '$DAYS days' AND p.servertime<now()-interval '$DAYS days' AND NOT EXISTS(SELECT 1 FROM tc_devices dv WHERE dv.positionid=p.id) ORDER BY p.id LIMIT 1000") || { rc=1; break; }
        [ -n "$inventory" ] || break
        values='' count=0
        while IFS=, read -r position provider epoch; do
            [[ "$position,$provider,$epoch" =~ ^[0-9]+,[0-9]+,[0-9]+$ ]] || { note "invalid source inventory; refusing retention"; exit 1; }
            values+="${values:+,}($position,$provider,to_timestamp($epoch))"; count=$((count+1))
        done <<< "$inventory"
        [ "$count" -le 1000 ] || { note "source inventory exceeded its bound"; exit 1; }
        safe=$(st_compose exec -T postgres psql -X -qAt -U smarttracker_app -d smarttracker -v ON_ERROR_STOP=1 -c "BEGIN READ ONLY; WITH candidates(id,provider,arrived) AS (VALUES $values) SELECT coalesce(string_agg(c.id::text,','),'') FROM candidates c LEFT JOIN tracking_gateway_devices g ON g.provider_device_id=c.provider WHERE g.device_id IS NULL OR c.arrived+interval '1 second'<=g.effective_from OR EXISTS(SELECT 1 FROM tracking_gateway_receipts r WHERE r.device_id=g.device_id AND r.position_id=c.id); COMMIT;") || { note "receipt verification failed; retaining source history"; rc=1; break; }
        if [ -z "$safe" ]; then note "retaining unreceipted gateway history; investigate ingest/audit lag"; break; fi
        [[ "$safe" =~ ^[0-9]+(,[0-9]+)*$ ]] || { note "invalid receipt response; refusing retention"; exit 1; }
        n=$(psql_gateway "WITH deleted AS (DELETE FROM tc_positions p WHERE p.id IN ($safe) AND p.servertime<now()-interval '$DAYS days' AND NOT EXISTS(SELECT 1 FROM tc_devices dv WHERE dv.positionid=p.id) RETURNING 1) SELECT count(*) FROM deleted") || { rc=1; break; }
        note "positions: removed $n receipt-verified source rows"
        [ "$n" -eq "$count" ] || { note "unreceipted rows retained; review gateway lag"; break; }
        [ $((SECONDS-start)) -lt "$BUDGET" ] || break
    done
else
    purge positions "WITH d AS (DELETE FROM tc_positions p WHERE p.id IN (SELECT id FROM tc_positions WHERE fixtime < now() - interval '$DAYS days' AND servertime < now() - interval '$DAYS days' AND NOT EXISTS (SELECT 1 FROM tc_devices dv WHERE dv.positionid = tc_positions.id) LIMIT $BATCH) RETURNING 1) SELECT count(*) FROM d" || rc=1
fi

if [ -d "$LOG_DIR" ]; then
    find "$LOG_DIR" -maxdepth 1 -type f -name 'tracker-server.log.*' -mtime +"$LOG_DAYS" -delete
fi
exit $rc
