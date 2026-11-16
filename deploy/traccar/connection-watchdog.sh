#!/usr/bin/env bash
# Connection watchdog (S11): counts established sockets on device ports, logs them, and restarts the
# gateway when its sockets exceed a threshold (connection leak / reconnect storm), with a cooldown.
# Run every 5 minutes by smarttracker-connection-watchdog.timer.
set -Euo pipefail

DEPLOY_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
# shellcheck source=../lib.sh
. "$DEPLOY_DIR/lib.sh"
GATEWAY_PORTS=${GATEWAY_PORTS:-"5015 5263"}
API_PORTS=${API_DEVICE_PORTS:-"5023 5027"}
THRESHOLD=${GATEWAY_SOCKET_THRESHOLD:-3000}
COOLDOWN=${GATEWAY_RESTART_COOLDOWN_SECONDS:-1800}
STAMP=${WATCHDOG_STAMP:-/var/lib/smarttracker/gateway-watchdog.last-restart}
TAG=smarttracker-watchdog

note() { logger -t "$TAG" -- "$*"; printf '%s\n' "$*"; }

count() {  # count "<ports>": established sockets whose local port is in the list (host namespace, after DNAT)
    local filter="" p
    for p in $1; do filter="${filter:+$filter or }sport = :$p"; done
    # Docker-published ports terminate in container namespaces; count conntrack entries instead when available.
    if command -v conntrack >/dev/null 2>&1; then
        local total=0 n
        for p in $1; do
            n=$(conntrack -L -p tcp --state ESTABLISHED --orig-port-dst "$p" 2>/dev/null | grep -c . || true)
            total=$((total + n))
        done
        echo "$total"
    else
        ss -Htn state established "( $filter )" | wc -l
    fi
}

gw=$(count "$GATEWAY_PORTS"); api=$(count "$API_PORTS")
note "established device sockets: gateway=$gw (ports $GATEWAY_PORTS) api=$api (ports $API_PORTS) threshold=$THRESHOLD"
mkdir -p "$(dirname "$STAMP")"
printf '%s gateway=%s api=%s\n' "$(date -u +%FT%TZ)" "$gw" "$api" > "$(dirname "$STAMP")/device-sockets.last"

if [ "$gw" -gt "$THRESHOLD" ]; then
    last=0; [ -f "$STAMP" ] && last=$(cat "$STAMP")
    now=$(date +%s)
    if [ $((now - last)) -lt "$COOLDOWN" ]; then
        note "gateway sockets above threshold but restart cooldown active; alerting only"
        "$DEPLOY_DIR/monitoring/alert.sh" "Gateway sockets $gw > $THRESHOLD (cooldown active)" || true
        exit 0
    fi
    note "gateway sockets $gw > $THRESHOLD: restarting gateway"
    echo "$now" > "$STAMP"
    st_compose restart traccar || { note "gateway restart failed"; exit 1; }
    "$DEPLOY_DIR/monitoring/alert.sh" "Gateway restarted by watchdog: $gw sockets > $THRESHOLD" || true
fi
