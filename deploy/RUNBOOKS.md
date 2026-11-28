# Smart Tracker operations runbooks

Target: one Hostinger VPS (4 vCPU, 16 GB RAM, 200 GB disk), Ubuntu 26.04 LTS, no control panel.
The Compose limits retain the conservative 4 GB baseline until measured tuning is justified.
Everything runs from the repository checkout at `/var/www/smarttracker` with secrets in
`/etc/smarttracker/smarttracker.env` (root, 0600). Verify locally and build release images on
the server using §2.1; hosted runners are disabled. Images retain the names
`ghcr.io/<repo>/{backend,web}:<git-sha>`.

| Path | Purpose |
|---|---|
| `deploy/compose.yml` | production stack (memory budget in the header) |
| `deploy/deploy.sh` | release, rollback, status |
| `deploy/host/` | hardening, firewall guard, unit installer, provider firewall rules |
| `deploy/backup/` | nightly dumps, WAL/base backups, offsite upload, restore drill |
| `deploy/monitoring/` | checks and alert delivery |
| `deploy/traccar/` | gateway retention and connection watchdog |
| `deploy/db/` | telemetry partition cutover (rehearsal only) |

---

## 1. First-time server bootstrap

Prerequisites from the owner: VPS host, a named sudo account with an SSH key, chosen SSH port,
admin source CIDRs, the domain, a fresh secret set, an S3-compatible bucket and alert destination.

1. **Base OS** (as the named sudo user): `sudo apt-get update && sudo apt-get -y full-upgrade && sudo reboot`.
2. **Docker Engine + compose plugin** from Docker's apt repository (pin the repository key; do not pipe
   remote scripts into a shell). Verify `docker compose version`.
3. **Deploy key**: create a repository-scoped, read-only ed25519 key on the server:
   `sudo ssh-keygen -t ed25519 -N '' -C smarttracker-deploy -f /root/.ssh/smarttracker_deploy`.
   Add the public key to the repository as a **read-only deploy key** (Settings → Deploy keys; leave
   write access unticked). Add to `/root/.ssh/config`:
   ```
   Host github-smarttracker
     HostName github.com
     User git
     IdentityFile /root/.ssh/smarttracker_deploy
     IdentitiesOnly yes
   ```
   Verify the host key fingerprint against GitHub's published fingerprints, then
   `sudo git clone git@github-smarttracker:<owner>/<repo>.git /var/www/smarttracker`.
4. **Registry token**: create a fine-grained/classic token with `read:packages` only. Log in once:
   `sudo docker login ghcr.io -u <account>` and paste the token at the prompt (never as an argument).
5. **Harden** (keep the current SSH session open throughout):
   `cd /var/www/smarttracker/deploy/host && sudo SSH_PORT=<port> ADMIN_USER=<user> ADMIN_ALLOW_IPS="<cidr>" ./harden.sh`.
   From a second terminal confirm `ssh -p <port> <user>@<host>` works before closing the first.
   Then configure the provider panel firewall exactly as `host/hostinger-firewall.md`.
   Re-run with `--check` at any time; exit code 2 means drift.
6. **Environment**: `sudo install -m 600 -o root -g root /var/www/smarttracker/deploy/env.example /etc/smarttracker/smarttracker.env`
   and fill in values with an editor. Generate secrets with `openssl rand -base64 32`; every identity distinct.
   `TRACKPRO_ALLOWED_ORIGINS` and `WEB_ALLOWED_ORIGINS` must contain `https://app.<domain>` (see §11).
7. **Units**: `sudo /var/www/smarttracker/deploy/host/install-units.sh` (creates state/backup/log directories,
   installs timers).
8. **Database identities** (new cluster only):
   ```
   cd /var/www/smarttracker/deploy
   sudo IMAGE_TAG=<sha> docker compose --env-file /etc/smarttracker/smarttracker.env up -d postgres
   sudo IMAGE_TAG=<sha> docker compose --env-file /etc/smarttracker/smarttracker.env exec -T postgres \
        psql -U postgres -d postgres -v smarttracker_new_cluster=1 -f - < ../backend/deploy/security/01-bootstrap-roles.sql
   sudo IMAGE_TAG=<sha> docker compose --env-file /etc/smarttracker/smarttracker.env exec postgres psql -U postgres -d postgres
   postgres=# \password smarttracker_migrator
   postgres=# \password smarttracker_app
   postgres=# \password smarttracker_reporting
   postgres=# \password smarttracker_traccar
   ```
   Paste each password from the env file at the prompt (never on a command line).
9. **DNS and first certificate**: §8.
10. **First release**: `sudo /var/www/smarttracker/deploy/deploy.sh <git-sha>` (§2).
11. **Owner account** (once, private input, nothing echoed):
    `sudo IMAGE_TAG=<sha> docker compose --env-file /etc/smarttracker/smarttracker.env run --rm -i backend create-owner --credentials-stdin`
    then type the email and password lines. The command creates only the protected owner.
12. **Backups**: configure rclone for root (`sudo rclone config`, S3-compatible remote with credentials limited
    to the bucket), set `BACKUP_REMOTE`, then run `sudo systemctl start smarttracker-pg-backup smarttracker-offsite-upload`
    and `sudo /var/www/smarttracker/deploy/backup/restore-drill.sh` once. Configure alerts (§13) and test
    `sudo /var/www/smarttracker/deploy/monitoring/alert.sh "test"`.

## 2. Deploy

From a clean checkout, `cd /var/www/smarttracker && sudo bash deploy/update.sh` fetches
`main`, permits only a fast-forward, and executes the updated release script for that exact SHA.
Local changes and concurrent deployments are refused. Private registry read access, the root-owned
environment file, database bootstrap, domains/TLS, and backup configuration must be ready before
the first release. Offsite mode requires `BACKUP_REMOTE` and rclone credentials. When the owner
explicitly chooses temporary local-only backups, set `DEPLOY_BACKUP_MODE=local`; backup catalogue
and checksum checks still gate migrations, but uploads are skipped and VPS loss would lose the backups.
Switch back to `offsite` once remote storage is available. This command does not bootstrap those services.

1. Complete the workstation checks and build the exact revision using §2.1.
2. `cd /var/www/smarttracker && sudo git fetch --prune && sudo git checkout --detach <sha>` (deploy scripts and
   configuration come from the same revision as the images).
3. `sudo deploy/deploy.sh <sha>`. The script: checks the env file and disk, pulls images, starts the data
   services, applies the D5 guard, takes unique pre-release database/role backups, verifies archive catalogues
   and local checksums, uploads and downloads/verifies the offsite copies in offsite mode, runs the one-shot `migrate` job, applies `02-application-grants.sql` as the
   migration owner, refreshes services, waits for health and HTTPS smoke checks, and records the tag in
   `/var/lib/smarttracker/release.state`.
   Release backups remain in `/var/backups/smarttracker/releases/` and `BACKUP_REMOTE/releases/`;
   automatic retention is intentionally not applied to these incident recovery archives. Monitor their disk use.
   A readable archive catalogue does not replace a successful restore drill. HTTPS smoke checks validate certificates.
4. If health checks fail it rolls API/web images back to the previous tag automatically and exits non-zero.
5. Pending V45/V46/V48 on a large `telemetry_events` (default > 500 000 rows) are refused. Schedule a window,
   announce it, then `sudo deploy/deploy.sh <sha> --allow-maintenance-migrations`. These builds lock ingest.

### 2.1 Releasing without hosted CI runners

Hosted CI runners are not used. Verify on a workstation before pushing (full backend test suite, web
type check, lint and production build), push to `main`, then on the server:

1. `cd /var/www/smarttracker && sudo git fetch --prune && sudo git merge --ff-only origin/main`
2. `sudo bash deploy/build-on-server.sh` builds both images for HEAD with the registry names and full-SHA tags.
   When only the API changed since the running release, `--reuse-web <running-sha>` re-tags the existing web image.
3. `sudo bash deploy/deploy.sh "$(git rev-parse HEAD)"`. Images found locally are used without a registry pull;
   every other step (backups, migrations, health checks, automatic rollback) is unchanged.

Migrations are forward-only and never auto-repaired. A failed migration leaves running services unchanged;
investigate with `docker compose run --rm migrate` output and the `flyway_schema_history` table. Never run
Flyway repair or edit history without a reviewed plan (see `backend/docs/DATABASE_ROLES.md`, V13 note).

## 3. Rollback

- `sudo deploy/deploy.sh --rollback` switches API/web to the previously recorded tag. It never touches data.
- Because schema changes are forward-only, every release must keep the previous application version
  compatible with the new schema (add columns/tables first; remove only in a later release).
- If the previous version cannot run on the new schema, restore (§4) is the only rollback: treat as an incident.
- Check `deploy.sh --status` and `journalctl -t smarttracker-deploy`.

## 4. Restore

> **Current state (20 Nov 2026, owner decision):** scheduled backups are disabled. The
> `smarttracker-pg-backup.timer` is not enabled and WAL archiving is off (`archive_command = '/bin/true'`).
> Only the pre-release dumps that `deploy.sh` writes to `/var/backups/smarttracker/releases/` exist, and they
> live on the VPS disk. Re-enable by restoring the archive command in `postgres/postgresql.conf`,
> reloading PostgreSQL, and running `systemctl enable --now smarttracker-pg-backup.timer`.


1. Stop writers: `docker compose stop backend traccar web`.
2. Pick the dump (`/var/backups/smarttracker/daily/<date>/` or `rclone copy <remote>/daily/<date> /tmp/restore`).
   Verify `sha256sum --check SHA256SUMS`.
3. Rehearse first: `deploy/backup/restore-drill.sh <dump>` (scratch database, auto-dropped).
4. Restore into a **new** database name, verify, then swap names in a short window:
   `CREATE DATABASE smarttracker_restore OWNER smarttracker_migrator;`
   `pg_restore -U postgres -d smarttracker_restore --no-owner --role=smarttracker_migrator <dump>`;
   run `02-application-grants.sql` against it (after renaming), then
   `ALTER DATABASE smarttracker RENAME TO smarttracker_before_restore; ALTER DATABASE smarttracker_restore RENAME TO smarttracker;`.
   Keep the old database until the restored service is verified.
5. Point-in-time recovery: restore the newest base backup before the target time into a fresh data volume,
   copy WAL from the spool/remote, set `restore_command` and `recovery_target_time`, start PostgreSQL alone.
   Rehearse this on a scratch VPS before relying on it.
6. Start services with `deploy.sh <current sha>` and record the incident.

## 5. Certificate renewal

- The `certbot` service renews every 12 h when due; its deploy hook touches `/etc/letsencrypt/renewal-marker`
  and nginx reloads within an hour after `nginx -t` passes.
- Manual: `docker compose run --rm --entrypoint certbot certbot renew --webroot -w /var/www/certbot`,
  then `docker compose exec nginx nginx -s reload`.
- `checks.sh certs` alerts at ≤ 21 days. If renewal fails: confirm DNS, port 80 open in both firewalls,
  and that `NGINX_MODE=tls` still serves `/.well-known/acme-challenge/`.

## 6. Secret rotation

One identity at a time; never reuse a value.
- **Database role**: `ALTER ROLE ... PASSWORD` via `\password` as `postgres`, update the env file, then
  `deploy.sh <current sha>` (migrator) or `docker compose up -d backend` / `traccar`.
- **Redis**: update `REDIS_PASSWORD`, `docker compose up -d redis backend`.
- **JWT**: move the current key to the previous-keys setting, set a new `TRACKPRO_JWT_SECRET` and
  `TRACKPRO_JWT_KEY_ID`, redeploy; remove the previous key after the refresh-token lifetime.
- **Provider keys / webhook secrets / AI key**: rotate at the provider, update the env file, `up -d backend`.
- **Registry token / deploy key**: create the new one, update, verify a pull/fetch, then revoke the old one.
- After any rotation run `checks.sh all` and record it.

## 7. Adding a device model

1. Confirm the protocol from the device documentation and a field unit.
2. Native models (GT06 family 5023, Teltonika 5027) need no gateway change.
3. Gateway models: add the protocol to `protocols.enable` and `<protocol>.port` in
   `backend/traccar/traccar.xml` (reviewed commit), publish the port in `/etc/smarttracker/compose.override.yml`
   (see `compose.override.example.yml`), add it to `TRACCAR_EXTRA_PORTS` in `/etc/smarttracker/firewall.env`,
   and add the same rule in the provider panel.
4. Deploy, run `sudo systemctl start smarttracker-firewall-guard`, and confirm a test unit reports.

## 8. DNS and Let's Encrypt on the VPS

Hostinger's bundled SSL applies to its web hosting products, not to a VPS; certificates here come from
Let's Encrypt via the `certbot` container.

1. DNS A records (and AAAA only if IPv6 is configured end to end) to the VPS address:
   `APP_DOMAIN` (browser workspace; this deployment uses the bare domain) and `www.` (redirects to it),
   `api.<domain>` (API/integrations), `gps.<domain>` (devices).
   Devices are configured with the `gps.` hostname (`DEVICE_HOSTNAME`), never the IP, so the server can move.
2. Set `NGINX_MODE=bootstrap`, deploy (or `docker compose up -d nginx`), then:
   ```
   docker compose run --rm --entrypoint certbot certbot certonly --webroot -w /var/www/certbot \
     --cert-name smarttracker -d <APP_DOMAIN> -d www.<APP_DOMAIN> -d api.<domain> -d gps.<domain> \
     --email <CERTBOT_EMAIL> --agree-tos --no-eff-email
   ```
3. Set `NGINX_MODE=tls`, `docker compose up -d nginx`, verify both hosts in a browser and with
   `curl -I https://app.<domain>/login`.
4. HSTS: only after every host serves valid HTTPS, set `HSTS_VALUE=max-age=31536000` and redeploy nginx.
   Add `includeSubDomains`/preload only when every subdomain is HTTPS-only.

## 9. Incident checklist

1. Record start time; announce internally.
2. `deploy.sh --status`; `docker compose ps`; `journalctl -t smarttracker-checks -t smarttracker-alert --since -1h`.
3. Resources: `free -m`, `df -h`, `docker stats --no-stream`. OOM: `journalctl -k | grep -i oom`.
4. Database: `docker compose exec postgres psql -U postgres -c "select pid,state,wait_event,query_start,left(query,80) from pg_stat_activity where datname='smarttracker'"`.
5. Devices: `journalctl -t smarttracker-watchdog -n 20`; socket counts per port.
6. Recent change? Roll back (§3). Data damage? Stop writers, preserve evidence, restore (§4).
7. Afterwards: timeline, cause, fix, follow-up items.

## 10. Telemetry retention and partitions

- Raw telemetry retention is off until approved: set `TELEMETRY_RETENTION_ENABLED=true` and
  `TELEMETRY_RETENTION_DAYS` (≥ 30). Bounded nightly batches; queued alert work and each device's newest
  row are kept.
- Gateway positions/events: 30 days via `smarttracker-gateway-retention.timer`.
- Monthly partitioning: `deploy/db/README.md` (rehearsal and window only).

## 11. Browser WebSocket path

The CI-built web image has no `NEXT_PUBLIC_API_BASE_URL`, so browsers open a same-origin socket:
`wss://app.<domain>/ws/websocket`. nginx proxies `/ws/` on `app.<domain>` to `backend:8080` with
Upgrade/Connection headers and a one-hour read timeout. The API's `TRACKPRO_ALLOWED_ORIGINS` must include
`https://app.<domain>` or the handshake is rejected; `deploy.sh` refuses to release otherwise.

## 12. AI provider

The 4 GB profile runs no local model. Configure a hosted OpenAI-compatible endpoint (`FLEET_AI_BASE_URL`,
`FLEET_AI_MODEL`, `FLEET_AI_API_KEY`) with a hard monthly spend cap in the provider account, keep
`FLEET_AI_MAX_TOKENS`/concurrency limits low, then set `TRACKPRO_AI_ENABLED=true`. The `local-ai` compose
profile (llama.cpp) is only for hosts with ≥ 8 GB RAM.

## 13. Monitoring and alerts

`smarttracker-checks.timer` (10 min): disk ≥ 80 %, certificates ≤ 21 days, backup/offsite/drill/WAL
freshness, container health, device sockets and watchdog liveness. Failing timers call
`smarttracker-alert@.service`. Configure `ALERT_WEBHOOK_URL` and/or `ALERT_EMAIL_TO` (msmtp with
`/etc/msmtprc`, mode 600). External uptime checks of `https://app.<domain>/login` and TCP 5023/5015 from
outside the VPS are still required (not provided here).

## 14. Private video evidence storage

The backend uses private S3-compatible R2 storage with IPv4-only DNS, path-style requests and
bounded multipart transfers. Set `VIDEO_STORAGE_ENDPOINT`, `VIDEO_STORAGE_BUCKET`,
`VIDEO_STORAGE_REGION=auto`, `VIDEO_STORAGE_ACCESS_KEY_ID` and `VIDEO_STORAGE_SECRET_ACCESS_KEY`
only in `/etc/smarttracker/smarttracker.env`. Keep the writer limited to this bucket and the VPS IPv4.
The writer needs object read/write/delete and list permission; it cannot change bucket CORS.

Direct browser playback needs a second bucket-scoped, **read-only** key with no source-IP restriction:
`VIDEO_STORAGE_SIGNING_ACCESS_KEY_ID` and `VIDEO_STORAGE_SIGNING_SECRET_ACCESS_KEY`. This key stays
on the server and only signs short-lived GET requests; users never receive its secret. The private
bucket must allow GET/HEAD CORS from `https://smarttracker.cloud` and `https://www.smarttracker.cloud`,
including the `Range` request header and exposed `Content-Length`, `Content-Range`, `Accept-Ranges`
and `ETag` headers. Do not enable public bucket access. A writer-signed link may work on the VPS
but fail with 403 in a user's browser because the signature retains the writer's IP restriction.
Without both signing variables, uploads remain available but playback returns 503 and storage health
reports `SIGNING_NOT_CONFIGURED`. Validate from outside the VPS before accepting this release.

Empty storage settings allow local fallback. Partial/invalid settings leave the application running
with storage unavailable and block local download fallback. A configured but unavailable provider
keeps original files on the persistent upload volume and durable upload retries in `video_media`.
No original is removed until the uploaded bytes pass SHA-256 verification and the database receipt
commits. Provider exception messages, signed URLs and storage credentials must never enter logs.

`GET /api/v1/video/media/{id}/link` enforces organisation/device scope, video licensing and the
ownership boundary before issuing a private GET link. Links expire after at most 15 minutes and
cannot outlive the object's retention deadline unless it is held. The legacy recorder file route
redirects the browser to storage; it does not proxy a large media body through the API or web server.
Legal holds require device-management access plus an administrator role and a reason, are audited,
and cannot be set once deletion has been claimed. Already issued links remain valid until expiry.

Routine, alarm and critical retention periods are 30, 90 and 180 days. Unclassified legacy recorder
attachments use the conservative alarm tier. Their old timestamp is receipt time; `captured_at`
remains unknown instead of fabricating a capture time. Device/ownership conflicts require review.
The upload worker runs on a separate bounded executor so provider delays do not block tracking jobs.
Daily retention runs at **03:30 Africa/Lagos**, skips holds and processes at most 100 expired items.
Provider deletion success creates a retained catalogue tombstone. Failed deletion records a sanitized
error class and waits until the next daily run. Monitor growing retry/backlog counts.

After release, run these minimal commands with the current release SHA and production environment:

```sh
cd /var/www/smarttracker/deploy
IMAGE_TAG=<full-sha> docker compose --env-file /etc/smarttracker/smarttracker.env run --rm --no-deps backend video-storage-check
IMAGE_TAG=<full-sha> docker compose --env-file /etc/smarttracker/smarttracker.env run --rm --no-deps backend video-media-migrate
IMAGE_TAG=<full-sha> docker compose --env-file /etc/smarttracker/smarttracker.env run --rm --no-deps backend video-media-retention
```

The first command uploads, verifies, signs, downloads and deletes only a random disposable probe.
It prints booleans, never a signed URL. It still requires a separate external-browser/CORS check.
The migration scans UUID-named `.data` files and adjacent JSON receipts under `/app/uploads/mettax`,
queues idempotent catalogue entries and attempts at most 10,000 uploads. Repeat safely after a
restart or provider recovery. Unresolved ownership, invalid metadata or pending retries produce a
nonzero exit status while preserving originals. Automatic discovery also runs in bounded batches.
After verified upload, original `.data` bytes are removed; small JSON receipts stay for legacy links.
No new recorder ports or firewall rules are introduced by storage alone.

`video-media-retention` explicitly runs the same leased expiry/hold-aware deletion path as the
daily job, for at most 100 items. It never deletes non-expired or held objects. It reports processed
items and pending delete retries, returning nonzero when provider deletions still require retry.

Rollback keeps the additive catalogue schema and every cloud object. A release predating cloud
storage cannot serve originals that have already been moved off disk: restore a compatible application
release to regain playback. Do not delete cloud objects, receipts or catalogue rows during rollback.
