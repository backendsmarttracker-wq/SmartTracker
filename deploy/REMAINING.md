# Operations layer: remaining work (paused 16 Nov 2026)

Done and committed: migrate command + validator modes (prod API needs no migration credentials),
V60 BRIN index, bounded telemetry retention job (off by default), DELETE least privilege in
01/02 SQL with PostGIS CI assertions, hosted AI endpoint option, deploy/compose.yml,
postgres/postgresql.conf, pg_hba.conf, redis/redis.conf, env.example, non-root backend Dockerfile.

Compose references files that do NOT exist yet (stack is not deployable until they do):
- deploy/nginx/nginx.conf, nginx/snippets/, nginx/templates/{tls,bootstrap}/, nginx/entrypoint.d/40-reload-on-renewal.sh
  (app.<domain>: /ws/ -> backend:8080 with Upgrade headers + long timeout, rest -> web:3000;
  api.<domain> -> backend:8080; rate limits, safe log format, TLS, headers, ACME webroot,
  /.well-known/nginx-health on port 80 for the container health check).
- deploy/compose.mettax.yml (5016-5018, 5270-5289) and compose.override.example.yml (extra Traccar ports).

Still open:
1. backend/traccar/traccar.xml hardening (protocols.enable allow-list, server.timeout 900, status.timeout 600,
   database.throttleUnknown, logger.rotate, own DB via env) + 30-day position retention SQL job +
   connection watchdog script and systemd timer.
2. deploy/host/: harden.sh (--check), firewall-guard.sh + service/timer (UFW + DOCKER-USER), hostinger-firewall.md.
3. deploy/deploy.sh: preflight, pull, migrate, 02 grants as migrator, V45/V46/V48 large-table guard,
   health checks, rollback to previous IMAGE_TAG state file.
4. deploy/backup/: pg-backup.sh, WAL spool + weekly base backup, offsite-upload.sh (rclone, verify, 30 daily/12 monthly),
   restore-drill.sh, timers, failure alert hook. WAL dir must be owned by the postgres image uid (999).
5. deploy/db/: telemetry_events partition cutover script + rehearsal steps (online conversion is unsafe:
   PK(id) and UNIQUE(device_id, ingest_key) would need the partition key; no FK references telemetry_events).
6. deploy/monitoring/ scripts + timers and deploy/RUNBOOKS.md (incl. same-origin wss://app.<domain>/ws/websocket,
   TRACKPRO_ALLOWED_ORIGINS must include https://app.<domain>).
7. CI deploy-config job (shellcheck, compose config, nginx -t, xmllint, postgresql.conf SHOW check,
   `java -version` via the Traccar image entrypoint) and images job depending on it.
8. Replace backend/docker-compose.prod.yml and backend/deploy.sh with pointers to deploy/; update
   backend/docs/DATABASE_ROLES.md (migrate job, DELETE allow-list) and FLEET_AI_SETUP.md/fleet-ai.md references.
   backend/deploy-signature-backend.sh and recover-telemetry-pool.sh still reference docker-compose.prod.yml (not owned here).

Unverified assumptions to check in CI/on the host: redis alpine uid/gid 999:1000, Traccar image has `java`
on PATH and wget, nginx read-only rootfs with the listed caps, pg_stat_statements preload in the PostGIS image.
Coordination: V60 is applied after V52; any V53-V59 added later on a database already at V60 needs outOfOrder
or renumbering.
