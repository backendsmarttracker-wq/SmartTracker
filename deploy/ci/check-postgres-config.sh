#!/usr/bin/env bash
# CI only: starts the pinned PostGIS image with deploy/postgres config and checks effective settings.
set -euo pipefail
image=$1
root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
wal=$(mktemp -d)
chmod 777 "$wal"
password=$(openssl rand -hex 16)
docker run -d --name pgconf --memory 1g --shm-size 256m -e POSTGRES_PASSWORD="$password" \
    -v "$root/deploy/postgres/postgresql.conf:/etc/postgresql/postgresql.conf:ro" \
    -v "$root/deploy/postgres/pg_hba.conf:/etc/postgresql/pg_hba.conf:ro" \
    -v "$wal:/wal-archive" "$image" postgres -c config_file=/etc/postgresql/postgresql.conf >/dev/null
trap 'docker logs pgconf 2>&1 | tail -n 40; docker rm -f pgconf >/dev/null' EXIT
for _ in $(seq 1 60); do
    if docker exec pgconf pg_isready -U postgres -h 127.0.0.1 -q 2>/dev/null && docker exec pgconf psql -U postgres -Atc 'select 1' >/dev/null 2>&1; then break; fi
    sleep 2
done
expect() {
    local got
    got=$(docker exec pgconf psql -U postgres -Atc "SHOW $1")
    if [ "$got" != "$2" ]; then echo "$1=$got, expected $2" >&2; exit 1; fi
    echo "$1=$got"
}
expect shared_buffers 512MB
expect effective_cache_size 1536MB
expect work_mem 8MB
expect maintenance_work_mem 128MB
expect max_connections 40
expect archive_mode on
expect wal_level replica
expect log_min_duration_statement 500ms
expect TimeZone UTC
expect hba_file /etc/postgresql/pg_hba.conf
expect shared_preload_libraries pg_stat_statements
docker exec pgconf psql -U postgres -Atqc "CREATE EXTENSION IF NOT EXISTS postgis; CREATE EXTENSION IF NOT EXISTS pg_stat_statements;"
# WAL archiving is disabled by owner decision: segments are acknowledged and discarded, never copied.
expect archive_command /bin/true
docker exec pgconf psql -U postgres -Atqc "CREATE TABLE wal_probe AS SELECT generate_series(1,1000) id; SELECT pg_switch_wal();" >/dev/null
sleep 3
if find "$wal" -maxdepth 1 -type f | grep -q .; then echo 'WAL archive received files although archiving is disabled' >&2; exit 1; fi
failed=$(docker exec pgconf psql -U postgres -Atc "SELECT failed_count FROM pg_stat_archiver")
if [ "$failed" != 0 ]; then echo "WAL archiver failures: $failed" >&2; exit 1; fi
echo 'WAL archiving disabled OK'
