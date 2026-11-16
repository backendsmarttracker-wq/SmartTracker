#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
umask 077
compose=(docker compose -f docker-compose.prod.yml)
# Build before changing the running service; dependencies and other projects stay up.
"${compose[@]}" build backend
backup_dir="${SMARTTRACK_BACKUP_DIR:-./backups}"
mkdir -p "$backup_dir"
backup_file="$backup_dir/pre-signature-$(date -u +%Y%m%dT%H%M%SZ).dump"
docker exec trackpro-postgres sh -lc 'exec pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$backup_file"
if [[ ! -s "$backup_file" ]]; then
  echo "Database backup is empty; backend was not changed." >&2
  exit 1
fi
# Check the archive structure before replacing the backend.
docker exec -i trackpro-postgres pg_restore --list < "$backup_file" > /dev/null
printf 'Database backup saved: %s\n' "$backup_file"
"${compose[@]}" up -d --no-deps backend
for ((attempt=0; attempt<60; attempt++)); do
  health="$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' trackpro-backend)"
  if [[ "$health" == healthy ]]; then
    echo 'SmartTrack backend is healthy. Verify login and scoped APIs before merging the web UI.'
    exit 0
  fi
  if [[ "$health" == exited || "$health" == dead ]]; then break; fi
  sleep 5
done
echo 'Backend readiness was not confirmed. Keep the web PR unmerged and inspect SmartTrack backend logs.' >&2
exit 1
