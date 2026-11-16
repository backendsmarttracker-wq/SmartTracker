# Separate database identities

Prepared scripts are for a fresh/disposable cluster only and have not been run on a server. Never execute them against the current production database.

1. On the new cluster, a bootstrap administrator runs `deploy/security/01-bootstrap-roles.sql` with psql, connected to its maintenance database and explicitly setting `smarttracker_new_cluster=1`.
2. Set fresh, distinct passwords through psql's interactive `\password` command for each login role. No password is embedded in a command argument or script. Newly created roles cannot authenticate by password until provisioned.
3. Configure Flyway with `TRACKPRO_DB_MIGRATION_USER=smarttracker_migrator` and its separate password. The API uses `TRACKPRO_DB_USER=smarttracker_app` and its own password. Both use the new `smarttracker` database URL.
4. Run the canonical migrations with the migration identity, then `02-application-grants.sql` as that same identity. Reapply the reviewed grant script after schema changes. V13's PostGIS extension is pre-created by the bootstrap administrator because ordinary migration roles cannot install privileged extensions.
5. Traccar uses database `smarttracker_traccar` and role `smarttracker_traccar`, with its own secret. Its HTTP admin credentials are a further separate identity. Keep port 8082 loopback-bound.

The API cannot create schemas, change Flyway history, update/delete audit events, create roles/databases or become the migration identity. The existing PostgreSQL append-only audit trigger provides another enforcement layer. The reporting account sees curated views only and cannot read password hashes, refresh tokens, device command passwords or raw payloads. It is for trusted platform reporting across tenants, not a tenant login; any tenant-facing reporting still requires application scope.

PostgreSQL's database owner cannot be confined from altering its own schema; keep the migration identity out of the running API's usual environment after the dedicated migration step when the release flow supports it. Until that migration-only release path is implemented, the existing application-startup Flyway configuration still receives both credentials. Moving to a separate migration job remains open.

The application startup validator rejects the default superuser name and shared app/migration names. It does not prove actual database grants; the scripts and role tests must establish those on the target cluster. Existing unexpected role memberships cause bootstrap to refuse rather than silently trusting them.

Verification is pending on disposable PostgreSQL: forward migration with the owner; app DML succeeds, DDL/history/audit mutation fails; reporting views work while base authentication tables are denied; each database rejects the other service's identity. The scripts are not yet a verified least-privilege deployment. Do not roll back to a shared/superuser credential; correct a specific missing grant after review.
