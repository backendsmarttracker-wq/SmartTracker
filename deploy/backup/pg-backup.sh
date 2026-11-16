#!/usr/bin/env bash
# Nightly logical backups (D8): pg_dump -Fc of smarttracker and smarttracker_traccar plus role
# definitions without passwords, with SHA-256 checksums. Weekly (BASEBACKUP_WEEKDAY, default 7=Sunday)
# also takes a physical base backup for point-in-time recovery from the archived WAL.
# Output: $BACKUP_DIR/daily/<UTC date>/, $BACKUP_DIR/base/<UTC date>.tar.gz. Local copies are kept
# for LOCAL_DAILY_DAYS (default 7); the offsite copy (offsite-upload.sh) holds 30 daily + 12 monthly.
set -Eeuo pipefail
umask 077

DEPLOY_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
# shellcheck source=../lib.sh
. "$DEPLOY_DIR/lib.sh"
export ST_TAG=smarttracker-backup
BACKUP_DIR=${BACKUP_DIR:-$(st_env BACKUP_DIR)}
BACKUP_DIR=${BACKUP_DIR:-/var/backups/smarttracker}
WAL_DIR=${WAL_ARCHIVE_DIR:-$(st_env WAL_ARCHIVE_DIR)}
WAL_DIR=${WAL_DIR:-$BACKUP_DIR/wal}
LOCAL_DAILY_DAYS=${LOCAL_DAILY_DAYS:-7}
LOCAL_BASE_KEEP=${LOCAL_BASE_KEEP:-2}
BASEBACKUP_WEEKDAY=${BASEBACKUP_WEEKDAY:-7}
DATE=$(date -u +%F)
OUT="$BACKUP_DIR/daily/$DATE"

fail() { st_log "FAILED: $*"; "$DEPLOY_DIR/monitoring/alert.sh" "Backup failed: $*" || true; exit 1; }
trap 'fail "unexpected error at line $LINENO"' ERR

[ "$(id -u)" -eq 0 ] || fail "run as root"
mkdir -p "$OUT" "$BACKUP_DIR/base"
st_compose exec -T postgres pg_isready -q -U postgres || fail "postgres is not ready"

for db in smarttracker smarttracker_traccar; do
    tmp="$OUT/$db.dump.partial"
    st_compose exec -T postgres pg_dump -U postgres -d "$db" -Fc -Z 6 --no-password > "$tmp" || fail "pg_dump $db"
    [ -s "$tmp" ] || fail "empty dump for $db"
    # Verify the archive's table of contents is readable before accepting it.
    st_compose exec -T postgres pg_restore --list < "$tmp" > /dev/null || fail "dump of $db is unreadable"
    mv "$tmp" "$OUT/$db.dump"
done
st_compose exec -T postgres pg_dumpall -U postgres --globals-only --no-role-passwords > "$OUT/globals.sql" || fail "globals"
(cd "$OUT" && sha256sum ./*.dump globals.sql > SHA256SUMS)
st_log "logical backup complete: $OUT ($(du -sh "$OUT" | cut -f1))"

if [ "$(date -u +%u)" = "$BASEBACKUP_WEEKDAY" ] || [ "${FORCE_BASEBACKUP:-}" = yes ]; then
    base="$BACKUP_DIR/base/$DATE.tar.gz"
    st_compose exec -T postgres pg_basebackup -U postgres -D - -Ft -z -X none -c fast -l "smarttracker-$DATE" > "$base.partial" \
        || fail "pg_basebackup"
    mv "$base.partial" "$base"
    sha256sum "$base" > "$base.sha256"
    st_log "base backup complete: $base"
    # Keep the newest LOCAL_BASE_KEEP base backups and the WAL needed since the oldest of them.
    mapfile -t bases < <(ls -1 "$BACKUP_DIR"/base/*.tar.gz 2>/dev/null | sort)
    if [ ${#bases[@]} -gt "$LOCAL_BASE_KEEP" ]; then
        for old in "${bases[@]:0:${#bases[@]}-LOCAL_BASE_KEEP}"; do rm -f "$old" "$old.sha256"; done
    fi
    oldest=$(ls -1 "$BACKUP_DIR"/base/*.tar.gz | sort | head -n 1)
    if [ -d "$WAL_DIR" ] && [ -n "$oldest" ]; then
        find "$WAL_DIR" -maxdepth 1 -type f ! -newer "$oldest" -mmin +1440 -delete
    fi
fi

find "$BACKUP_DIR/daily" -mindepth 1 -maxdepth 1 -type d -mtime +"$LOCAL_DAILY_DAYS" -exec rm -rf {} +
date -u +%s > "$BACKUP_DIR/.last-local-success"
