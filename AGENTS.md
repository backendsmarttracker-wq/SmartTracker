# Deployment operations

- GitHub release identity: `backendsmarttracker-wq` (owner-confirmed 2026-11-23).
  Use this account to push and monitor releases for this repository.
- The SmartTracker SSH alias uses port `41022`. Always specify that port for
  production connections; do not connect on port 22.

- Read `deploy/RUNBOOKS.md` before changing server configuration or releasing.
- The server checkout is `/var/www/smarttracker`. Use `sudo bash deploy/update.sh`
  for updates, and `sudo bash deploy/deploy.sh --rollback` for application rollback.
- Keep deployment scripts, service definitions and templates tracked. Keep real
  credentials in `/etc/smarttracker/smarttracker.env` (root-owned, mode 0600).
  Keep private SSH keys, registry logins and host overrides outside the checkout.
- Do not use the legacy `backend/deploy.sh` server-build deployment path.
- New-host setup does not authorize changing an existing production server or its data.
- Run `bash deploy/ci/test-release.sh` and the deployment configuration checks
  after changing release logic. Rollback never reverses database migrations.
- Local-only backup mode is an explicit temporary choice. Offsite mode is the default;
  a local dump cannot protect against loss of the VPS or disk.
