#!/usr/bin/env bash
# Installs and enables the Smart Tracker systemd units from deploy/systemd (idempotent).
# The repository checkout must live at /var/www/smarttracker (units call scripts there).
set -Eeuo pipefail
SRC=$(cd "$(dirname "${BASH_SOURCE[0]}")/../systemd" && pwd)
[ "$(id -u)" -eq 0 ] || { echo "run as root" >&2; exit 1; }
[ -d /var/www/smarttracker/deploy ] || { echo "expected the repository at /var/www/smarttracker" >&2; exit 1; }
install -d -m 0700 /var/lib/smarttracker /var/lib/smarttracker/checks
install -d -m 0755 /var/log/smarttracker /var/log/smarttracker/traccar
install -d -m 0700 /var/backups/smarttracker /var/backups/smarttracker/daily /var/backups/smarttracker/base
# WAL spool is written by the PostgreSQL container user (uid/gid 999 in the Debian-based PostGIS image).
install -d -m 0700 -o 999 -g 999 /var/backups/smarttracker/wal
for unit in "$SRC"/*.service "$SRC"/*.timer; do install -m 0644 "$unit" /etc/systemd/system/; done
systemctl daemon-reload
for timer in "$SRC"/*.timer; do systemctl enable --now "$(basename "$timer")"; done
systemctl list-timers 'smarttracker-*' --no-pager
