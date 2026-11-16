# Operations layer: status and remaining items (16 Nov 2026)

All planned deliverables are committed: migrate command and validator modes, V60 BRIN index,
bounded telemetry retention, DELETE least privilege, hosted AI option, compose stack, PostgreSQL/Redis
config, nginx, deploy.sh (D5 guard + rollback), host hardening and firewall guard, gateway hardening,
retention and watchdog, backups/offsite/restore drill, partition cutover script, monitoring, runbooks,
CI deploy-config job, and retirement of the legacy server-build path.

## Validated only in CI (Docker is not available on the authoring machine)

- `docker compose config` and compose policy, `nginx -t`, ShellCheck, gateway image runtime,
  effective PostgreSQL settings and WAL archiving, Redis user/auth/eviction policy.
- PostGIS container test: migrate command as the migration role, DELETE allow-list, default privileges.

## Not validated anywhere yet (needs the VPS or a staging host)

- harden.sh / firewall-guard.sh on Ubuntu 24.04 (ssh.socket port change, exact `iptables -S` formatting
  of the DOCKER-USER rules — a formatting mismatch causes an hourly rebuild logged as a correction).
- deploy.sh end to end, including rollback, the HTTPS smoke check and the V45/V46/V48 guard.
- nginx read-only root with the listed capabilities, the renewal reload watcher, OCSP behaviour.
- Backups: pg_basebackup over the local socket, rclone verification against the chosen provider,
  restore drill with a real dump, point-in-time recovery rehearsal.
- Gateway retention SQL against the real gateway schema; watchdog conntrack counts.
- Third-party images are pinned by version, not digest; pin digests at first deployment.

## Owner inputs still required

Host, named sudo account and key, SSH port and admin CIDRs, domain and DNS, newly generated service
credentials, an S3-compatible bucket, alert destination, approved telemetry retention period, installed device models (gateway
allow-list and ports), hosted AI provider with a spend cap.

## Coordination notes

- Telemetry partitioning stays a rehearsed cutover (deploy/db/README.md): the V54 foreign key and the
  idempotency unique key need an owner-approved redesign first.
- Any new code path that deletes from a table must be added to the DELETE allow-list in
  backend/deploy/security/02-application-grants.sql.
