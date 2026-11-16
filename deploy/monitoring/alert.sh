#!/usr/bin/env bash
# Delivers one alert line. Usage: alert.sh "<message>"
# Delivery (first configured wins, both may be set):
#   ALERT_WEBHOOK_URL  POST JSON {"text": "..."} (chat webhook or incident tool)
#   ALERT_EMAIL_TO     email through msmtp (configure /etc/msmtprc; never commit credentials)
#   ALERT_COMMAND      custom command; the message is passed on stdin
# Always logs to journald (tag smarttracker-alert) so nothing is lost when delivery fails.
set -Euo pipefail

DEPLOY_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
# shellcheck source=../lib.sh
. "$DEPLOY_DIR/lib.sh"
msg="[$(hostname -s)] ${1:?message required}"
logger -t smarttracker-alert -p user.warning -- "$msg" 2>/dev/null || true

webhook=${ALERT_WEBHOOK_URL:-$(st_env ALERT_WEBHOOK_URL)}
email=${ALERT_EMAIL_TO:-$(st_env ALERT_EMAIL_TO)}
custom_command=${ALERT_COMMAND:-$(st_env ALERT_COMMAND)}
delivered=no

if [ -n "$webhook" ]; then
    payload=$(jq -cn --arg text "$msg" '{text: $text}')
    if curl -fsS --max-time 10 -H 'Content-Type: application/json' --data "$payload" "$webhook" >/dev/null; then delivered=yes; fi
fi
if [ -n "$email" ] && command -v msmtp >/dev/null 2>&1; then
    if printf 'To: %s\nSubject: Smart Tracker alert\n\n%s\n' "$email" "$msg" | msmtp -t; then delivered=yes; fi
fi
if [ -n "$custom_command" ]; then
    if printf '%s\n' "$msg" | sh -c "$custom_command"; then delivered=yes; fi
fi
if [ "$delivered" = no ]; then
    logger -t smarttracker-alert -p user.err -- "alert delivery failed or not configured: $msg" 2>/dev/null || true
    exit 1
fi
