#!/usr/bin/env bash
# Restore drill (D8): restores the newest smarttracker dump into a uniquely named scratch database
# on the same cluster, checks row counts in key tables against minimums, then drops ONLY that
# scratch database. It refuses to target any database not created by this run and never touches
# live data.  Usage: restore-drill.sh [path/to/smarttracker.dump]
set -Eeuo pipefail
umask 077

DEPLOY_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
# shellcheck source=../lib.sh
. "$DEPLOY_DIR/lib.sh"
export ST_TAG=smarttracker-restore-drill
BACKUP_DIR=${BACKUP_DIR:-$(st_env BACKUP_DIR)}
BACKUP_DIR=${BACKUP_DIR:-/var/backups/smarttracker}
SCRATCH="drill_smarttracker_$(date -u +%Y%m%d%H%M%S)_$RANDOM"
CREATED=no

fail() { st_log "FAILED: $*"; "$DEPLOY_DIR/monitoring/alert.sh" "Restore drill failed: $*" || true; exit 1; }
psql_admin() { st_compose exec -T postgres psql -X -U postgres -v ON_ERROR_STOP=1 -Atq "$@"; }

cleanup() {
    if [ "$CREATED" = yes ]; then
        case "$SCRATCH" in
            drill_smarttracker_*) psql_admin -d postgres -c "DROP DATABASE IF EXISTS \"$SCRATCH\" WITH (FORCE)" || st_log "could not drop $SCRATCH; remove it manually" ;;
            *) st_log "refusing to drop unexpected database name $SCRATCH" ;;
        esac
    fi
}
trap cleanup EXIT
trap 'fail "unexpected error at line $LINENO"' ERR

dump=${1:-$(ls -1 "$BACKUP_DIR"/daily/*/smarttracker.dump 2>/dev/null | sort | tail -n 1)}
[ -n "$dump" ] && [ -s "$dump" ] || fail "no smarttracker dump found"
case "$SCRATCH" in smarttracker|smarttracker_traccar|postgres|template*) fail "refusing live/system database name";; esac
[[ "$SCRATCH" =~ ^drill_smarttracker_[0-9]{14}_[0-9]+$ ]] || fail "unexpected scratch name"
exists=$(psql_admin -d postgres -c "SELECT 1 FROM pg_database WHERE datname='$SCRATCH'")
[ -z "$exists" ] || fail "scratch database name already exists; refusing"

st_log "restoring $dump into $SCRATCH"
psql_admin -d postgres -c "CREATE DATABASE \"$SCRATCH\" OWNER postgres"
CREATED=yes
psql_admin -d "$SCRATCH" -c "CREATE EXTENSION IF NOT EXISTS postgis"
st_compose exec -T postgres pg_restore -U postgres -d "$SCRATCH" --no-owner --no-privileges --exit-on-error --single-transaction < "$dump" \
    || fail "pg_restore into $SCRATCH failed"

report=""
check() {  # check <table> <minimum rows>
    local n
    n=$(psql_admin -d "$SCRATCH" -c "SELECT count(*) FROM public.$1") || fail "table $1 missing in restore"
    report="$report $1=$n"
    [ "$n" -ge "$2" ] || fail "table $1 has $n rows (< $2)"
}
check flyway_schema_history 1
check roles 1
check users 1
check organisations 1
check devices 0
check telemetry_events 0
version=$(psql_admin -d "$SCRATCH" -c "SELECT max(installed_rank) FROM flyway_schema_history WHERE success")
failed=$(psql_admin -d "$SCRATCH" -c "SELECT count(*) FROM flyway_schema_history WHERE NOT success")
[ "$failed" = 0 ] || fail "restored migration history contains failed entries"
st_log "restore drill OK from $(basename "$(dirname "$dump")"):$report migrations=$version"
date -u +%s > "$BACKUP_DIR/.last-restore-drill-success"
