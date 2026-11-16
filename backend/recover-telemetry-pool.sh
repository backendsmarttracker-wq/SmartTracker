#!/usr/bin/env bash
# Run from the backend repository on the VPS after pulling the fix.
set -euo pipefail
cd "$(dirname "$0")"
compose=(docker compose -f docker-compose.prod.yml)

# Complete the build before interrupting the currently running backend.
"${compose[@]}" build backend
logfile="telemetry-pool-incident-$(date -u +%Y%m%dT%H%M%SZ).log"
docker exec trackpro-postgres sh -lc 'psql -P pager=off -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT pid, state, now()-query_start AS query_age, query FROM pg_stat_activity WHERE datname=current_database() AND pid <> pg_backend_pid();"' > "$logfile"

docker stop trackpro-backend
# Cancel only stale telemetry SELECTs. Stored telemetry and database volumes are untouched.
if ! docker exec -i trackpro-postgres sh -lc 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
SELECT pid, pg_cancel_backend(pid) AS cancelled
FROM pg_stat_activity
WHERE datname=current_database()
  AND pid <> pg_backend_pid()
  AND backend_type='client backend'
  AND state='active'
  AND query LIKE 'select te1_0.%'
  AND query_start < now() - interval '90 seconds';
SQL
then
  "${compose[@]}" up -d --no-deps backend
  echo "Database cancellation failed; backend restart requested. Inspect the logs."
  exit 1
fi
# A stopped V29 concurrent build can leave an invalid index. Keep valid indexes intact.
docker exec -i trackpro-postgres sh -lc 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
SELECT pid, pg_cancel_backend(pid) AS cancelled_migration
FROM pg_stat_activity
WHERE datname=current_database() AND pid <> pg_backend_pid()
  AND backend_type='client backend' AND state='active'
  AND query ILIKE '%CREATE INDEX CONCURRENTLY%'
  AND (query LIKE '%idx_telemetry_device_received_id%'
       OR query LIKE '%idx_telemetry_device_position_received_id%');
SELECT format('DROP INDEX CONCURRENTLY %I.%I', n.nspname, c.relname)
FROM pg_index i
JOIN pg_class c ON c.oid=i.indexrelid
JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE i.indrelid='telemetry_events'::regclass AND NOT i.indisvalid
  AND c.relname IN ('idx_telemetry_device_received_id', 'idx_telemetry_device_position_received_id')
\gexec
SQL
"${compose[@]}" up -d --no-deps backend
"${compose[@]}" ps backend
healthy=false
for ((attempt=1; attempt<=60; attempt++)); do
  state=$(docker inspect --format '{{.State.Running}} {{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' trackpro-backend)
  if [[ "$state" == "true healthy" ]]; then healthy=true; break; fi
  if [[ "$state" == false* ]]; then break; fi
  if (( attempt % 6 == 1 )); then echo "Waiting for backend health ($attempt/60): $state"; fi
  sleep 5
done
if [[ "$healthy" != true ]]; then
  docker logs --tail 150 trackpro-backend 2>&1
  echo "Backend is not healthy yet. Recovery is not verified."
  exit 1
fi
echo "Backend health check passed. Test login and alerts."
echo "Pre-restart database activity saved to $logfile"
echo "If startup fails, run: docker logs --tail 150 trackpro-backend"
