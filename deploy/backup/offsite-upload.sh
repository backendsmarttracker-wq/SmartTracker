#!/usr/bin/env bash
# Copies backups to an S3-compatible remote with rclone and verifies them (D8).
# Remote: BACKUP_REMOTE (e.g. offsite:smarttracker-backups), defined in root's rclone.conf on the server.
# Layout: daily/<date>/ (30 kept), monthly/<YYYY-MM>/ (12 kept), base/ (5 newest), wal/ (35 days).
# Fails loudly (non-zero + alert) if the remote is unset, unreachable or a verification fails.
set -Eeuo pipefail
umask 077

DEPLOY_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
# shellcheck source=../lib.sh
. "$DEPLOY_DIR/lib.sh"
export ST_TAG=smarttracker-offsite
BACKUP_DIR=${BACKUP_DIR:-$(st_env BACKUP_DIR)}
BACKUP_DIR=${BACKUP_DIR:-/var/backups/smarttracker}
WAL_DIR=${WAL_ARCHIVE_DIR:-$(st_env WAL_ARCHIVE_DIR)}
WAL_DIR=${WAL_DIR:-$BACKUP_DIR/wal}
REMOTE=${BACKUP_REMOTE:-$(st_env BACKUP_REMOTE)}
DAILY_KEEP=${REMOTE_DAILY_KEEP:-30}
MONTHLY_KEEP=${REMOTE_MONTHLY_KEEP:-12}
BASE_KEEP=${REMOTE_BASE_KEEP:-5}
WAL_DAYS=${REMOTE_WAL_DAYS:-35}
RCLONE=(rclone --config "${RCLONE_CONFIG:-/root/.config/rclone/rclone.conf}" --retries 3 --low-level-retries 10 --stats 0)

fail() { st_log "FAILED: $*"; "$DEPLOY_DIR/monitoring/alert.sh" "Offsite backup failed: $*" || true; exit 1; }
trap 'fail "unexpected error at line $LINENO"' ERR

[ -n "$REMOTE" ] || fail "BACKUP_REMOTE is not set; backups exist only on this server"
command -v rclone >/dev/null || fail "rclone is not installed"
"${RCLONE[@]}" lsf "$REMOTE" --max-depth 1 > /dev/null || fail "remote $REMOTE is unreachable"

latest=$(ls -1d "$BACKUP_DIR"/daily/*/ 2>/dev/null | sort | tail -n 1)
[ -n "$latest" ] || fail "no local daily backup to upload"
day=$(basename "$latest")
[ -f "$latest/SHA256SUMS" ] || fail "daily backup $day has no checksums"
(cd "$latest" && sha256sum --check --quiet SHA256SUMS) || fail "local checksum mismatch in $day"

"${RCLONE[@]}" copy "$latest" "$REMOTE/daily/$day"
# Size and hash comparison against the remote copy (MD5/ETag where the backend supports it, else size).
"${RCLONE[@]}" check "$latest" "$REMOTE/daily/$day" --one-way || fail "remote verification failed for daily/$day"

month=${day:0:7}
if ! "${RCLONE[@]}" lsf "$REMOTE/monthly/$month/" > /dev/null 2>&1 || [ -z "$("${RCLONE[@]}" lsf "$REMOTE/monthly/$month/" 2>/dev/null)" ]; then
    "${RCLONE[@]}" copy "$REMOTE/daily/$day" "$REMOTE/monthly/$month"
    "${RCLONE[@]}" check "$latest" "$REMOTE/monthly/$month" --one-way || fail "remote verification failed for monthly/$month"
    st_log "monthly copy created: $month"
fi

if [ -d "$BACKUP_DIR/base" ]; then
    "${RCLONE[@]}" copy "$BACKUP_DIR/base" "$REMOTE/base" --include '*.tar.gz' --include '*.sha256'
    "${RCLONE[@]}" check "$BACKUP_DIR/base" "$REMOTE/base" --one-way --include '*.tar.gz' || fail "base backup verification failed"
fi
if [ -d "$WAL_DIR" ]; then
    "${RCLONE[@]}" copy "$WAL_DIR" "$REMOTE/wal" --exclude '*.tmp'
    "${RCLONE[@]}" check "$WAL_DIR" "$REMOTE/wal" --one-way --exclude '*.tmp' || fail "WAL verification failed"
fi

# Remote retention: newest N daily and monthly directories, newest base backups, WAL by age.
prune_dirs() {  # prune_dirs <path> <keep>
    local path=$1 keep=$2 dirs
    mapfile -t dirs < <("${RCLONE[@]}" lsf --dirs-only "$REMOTE/$path/" | sed 's#/$##' | sort)
    if [ ${#dirs[@]} -gt "$keep" ]; then
        for d in "${dirs[@]:0:${#dirs[@]}-keep}"; do "${RCLONE[@]}" purge "$REMOTE/$path/$d"; st_log "pruned $path/$d"; done
    fi
}
prune_dirs daily "$DAILY_KEEP"
prune_dirs monthly "$MONTHLY_KEEP"
mapfile -t bases < <("${RCLONE[@]}" lsf "$REMOTE/base/" --include '*.tar.gz' | sort)
if [ ${#bases[@]} -gt "$BASE_KEEP" ]; then
    for b in "${bases[@]:0:${#bases[@]}-BASE_KEEP}"; do "${RCLONE[@]}" deletefile "$REMOTE/base/$b"; "${RCLONE[@]}" deletefile "$REMOTE/base/$b.sha256" || true; done
fi
"${RCLONE[@]}" delete "$REMOTE/wal" --min-age "${WAL_DAYS}d"

date -u +%s > "$BACKUP_DIR/.last-offsite-success"
st_log "offsite upload verified: daily/$day"
