#!/usr/bin/env bash
# Host checks for the Smart Tracker VPS, run by smarttracker-checks.timer (every 10 minutes).
#   checks.sh [all|disk|certs|backups|containers|sockets]
# Each failing check alerts at most once per ALERT_REPEAT_MINUTES (default 60) and logs every run.
set -Euo pipefail

DEPLOY_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
# shellcheck source=../lib.sh
. "$DEPLOY_DIR/lib.sh"
export ST_TAG=smarttracker-checks
STATE=${CHECK_STATE_DIR:-/var/lib/smarttracker/checks}
DISK_PCT=${DISK_ALERT_PERCENT:-80}
CERT_DAYS=${CERT_ALERT_DAYS:-21}
BACKUP_HOURS=${BACKUP_MAX_AGE_HOURS:-26}
OFFSITE_HOURS=${OFFSITE_MAX_AGE_HOURS:-30}
DRILL_DAYS=${RESTORE_DRILL_MAX_AGE_DAYS:-35}
SOCKET_MAX=${DEVICE_SOCKET_ALERT:-5000}
REPEAT=${ALERT_REPEAT_MINUTES:-60}
BACKUP_DIR=${BACKUP_DIR:-$(st_env BACKUP_DIR)}
BACKUP_DIR=${BACKUP_DIR:-/var/backups/smarttracker}
FAILED=0
mkdir -p "$STATE"

problem() {  # problem <check id> <message>
    FAILED=1
    st_log "PROBLEM $1: $2"
    local stamp="$STATE/$1.alerted"
    if [ ! -f "$stamp" ] || [ -n "$(find "$stamp" -mmin +"$REPEAT")" ]; then
        "$DEPLOY_DIR/monitoring/alert.sh" "$2" && touch "$stamp"
    fi
}
resolved() { if [ -f "$STATE/$1.alerted" ]; then rm -f "$STATE/$1.alerted"; "$DEPLOY_DIR/monitoring/alert.sh" "RESOLVED $1" || true; fi; }

age_hours() { [ -f "$1" ] && echo $(( ($(date +%s) - $(cat "$1")) / 3600 )) || echo 999999; }

check_disk() {
    local bad=""
    while read -r pct mount; do
        pct=${pct%\%}
        [ "$pct" -ge "$DISK_PCT" ] && bad="$bad $mount=${pct}%"
    done < <(df -P -x tmpfs -x devtmpfs -x overlay -x squashfs | awk 'NR>1 {print $5, $6}')
    if [ -n "$bad" ]; then problem disk "Disk usage at or above ${DISK_PCT}%:$bad"; else resolved disk; fi
}

check_certs() {
    local domains d end left bad=""
    domains="$(st_env APP_DOMAIN) $(st_env API_DOMAIN)"
    [ "$(st_env NGINX_MODE)" = bootstrap ] && return 0
    for d in $domains; do
        [ -n "$d" ] || continue
        end=$(echo | openssl s_client -connect 127.0.0.1:443 -servername "$d" 2>/dev/null | openssl x509 -noout -enddate 2>/dev/null | cut -d= -f2)
        if [ -z "$end" ]; then bad="$bad $d=unreadable"; continue; fi
        left=$(( ($(date -d "$end" +%s) - $(date +%s)) / 86400 ))
        [ "$left" -le "$CERT_DAYS" ] && bad="$bad $d=${left}d"
    done
    if [ -n "$bad" ]; then problem certs "TLS certificate expiry within ${CERT_DAYS} days or unreadable:$bad"; else resolved certs; fi
}

check_backups() {
    local local_age offsite_age drill_age msg=""
    local_age=$(age_hours "$BACKUP_DIR/.last-local-success")
    offsite_age=$(age_hours "$BACKUP_DIR/.last-offsite-success")
    drill_age=$(age_hours "$BACKUP_DIR/.last-restore-drill-success")
    [ "$local_age" -gt "$BACKUP_HOURS" ] && msg="$msg local=${local_age}h"
    [ "$offsite_age" -gt "$OFFSITE_HOURS" ] && msg="$msg offsite=${offsite_age}h"
    [ "$drill_age" -gt $((DRILL_DAYS * 24)) ] && msg="$msg restore-drill=$((drill_age / 24))d"
    local wal_newest
    wal_newest=$(find "$(st_env WAL_ARCHIVE_DIR)" -maxdepth 1 -type f -mmin -60 2>/dev/null | head -n 1)
    [ -z "$wal_newest" ] && msg="$msg wal-archive=no-file-in-60min"
    if [ -n "$msg" ]; then problem backups "Backup freshness:$msg"; else resolved backups; fi
}

check_containers() {
    local bad="" line
    while read -r line; do
        [ -n "$line" ] && bad="$bad $line"
    done < <(st_compose ps --all --format '{{.Service}} {{.State}} {{.Health}}' 2>/dev/null \
                | awk '$1!="migrate" && $1!="certbot" && ($2!="running" || ($3!="" && $3!="healthy")) {print $1"="$2"/"$3}')
    if ! st_compose ps --status running --services 2>/dev/null | grep -qx backend; then bad="$bad backend=not-running"; fi
    if [ -n "$bad" ]; then problem containers "Unhealthy containers:$bad"; else resolved containers; fi
}

check_sockets() {
    local file="/var/lib/smarttracker/device-sockets.last" gw api
    [ -f "$file" ] || return 0
    gw=$(sed -n 's/.*gateway=\([0-9]*\).*/\1/p' "$file"); api=$(sed -n 's/.*api=\([0-9]*\).*/\1/p' "$file")
    if [ $(( ${gw:-0} + ${api:-0} )) -gt "$SOCKET_MAX" ]; then problem sockets "Device sockets high: gateway=$gw api=$api (> $SOCKET_MAX)"; else resolved sockets; fi
    if [ -n "$(find "$file" -mmin +20)" ]; then problem watchdog "Connection watchdog has not run for 20 minutes"; else resolved watchdog; fi
}

case "${1:-all}" in
    disk) check_disk ;; certs) check_certs ;; backups) check_backups ;;
    containers) check_containers ;; sockets) check_sockets ;;
    all) check_disk; check_containers; check_sockets; check_backups; check_certs ;;
    *) echo "usage: $0 [all|disk|certs|backups|containers|sockets]" >&2; exit 2 ;;
esac
[ "$FAILED" -eq 0 ] && st_log "all requested checks passed"
exit "$FAILED"
