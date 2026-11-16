# Separate database identities

Prepared scripts are for a fresh/disposable cluster only and have not been run on a server. Never execute them against the current production database.

## V13 compatibility correction · 16 November 2026

The first disposable CI run proved that V13's nonessential `COMMENT ON EXTENSION postgis` fails when bootstrap owns the extension and the migration account has restricted privileges. That statement has been removed; application tables, spatial functions and indexes are unchanged. Bootstrap retains extension ownership. Do not grant superuser or extension ownership to the application/migration accounts to work around this.

This changes V13's Flyway checksum. A database restored from an earlier release may therefore reject validation. Before using that restored database, the operator must compare its recorded migration history with the reviewed old and new V13 sources in staging, confirm the extension comment is the only semantic difference, and authorise a narrowly reviewed checksum reconciliation. Do not automatically run Flyway repair or weaken checksum validation. Fresh databases require no reconciliation. No existing database or migration-history row was modified by this source change.

1. On the new cluster, a bootstrap administrator runs `deploy/security/01-bootstrap-roles.sql` with psql, connected to its maintenance database and explicitly setting `smarttracker_new_cluster=1`.
2. Set fresh, distinct passwords through psql's interactive `\password` command for each login role. No password is embedded in a command argument or script. Newly created roles cannot authenticate by password until provisioned.
3. Configure Flyway with `TRACKPRO_DB_MIGRATION_USER=smarttracker_migrator` and its separate password. The API uses `TRACKPRO_DB_USER=smarttracker_app` and its own password. Both use the new `smarttracker` database URL.
4. Run the canonical migrations with the migration identity, then `02-application-grants.sql` as that same identity. Reapply the reviewed grant script after schema changes. V13's PostGIS extension is pre-created by the bootstrap administrator because ordinary migration roles cannot install privileged extensions.
5. Traccar uses database `smarttracker_traccar` and role `smarttracker_traccar`, with its own secret. Its HTTP admin credentials are a further separate identity. Keep port 8082 loopback-bound.

The API cannot create schemas, change Flyway history, update/delete audit events, create roles/databases or become the migration identity. The existing PostgreSQL append-only audit trigger provides another enforcement layer. The reporting account sees curated views only and cannot read password hashes, refresh tokens, device command passwords or raw payloads. It is for trusted platform reporting across tenants, not a tenant login; any tenant-facing reporting still requires application scope.

PostgreSQL's database owner cannot be confined from altering its own schema, so the migration identity is kept out of the running API. Releases run the one-shot `migrate` job (`java -jar app.jar migrate`, the `migrate` service in deploy/compose.yml) with only the database URL and migration credentials; the prod API starts with Flyway disabled (`TRACKPRO_FLYWAY_AT_STARTUP=false`) and receives no migration credentials. Setting it to true re-enables startup migration and makes the validator require both credentials again. The command never runs Flyway clean or repair.

## DELETE least privilege (D6)

New tables created by the migration owner receive SELECT, INSERT and UPDATE only (01 default privileges). 02-application-grants.sql revokes DELETE everywhere and grants it, in the same transaction, only on the reviewed list of tables the code deletes from (JPA deletes, join/collection tables, JDBC deletes and the bounded telemetry retention job). Rows removed by ON DELETE CASCADE/SET NULL need no grant because PostgreSQL runs referential actions as the table owner. Audit and ledger tables (AI action audit, SMS audit, licence operations, command attempts, webhook receipts, report runs) are therefore not deletable by the API; UPDATE remains where the code updates status/outcome columns. A new code path that deletes from another table needs a reviewed addition to that list; the PostGIS role test asserts both directions.

The application startup validator rejects the default superuser name and shared app/migration names. It does not prove actual database grants; the scripts and role tests must establish those on the target cluster. Existing unexpected role memberships cause bootstrap to refuse rather than silently trusting them.

Verification is pending on disposable PostgreSQL: forward migration with the owner; app DML succeeds, DDL/history/audit mutation fails; reporting views work while base authentication tables are denied; each database rejects the other service's identity. The scripts are not yet a verified least-privilege deployment. Do not roll back to a shared/superuser credential; correct a specific missing grant after review.
