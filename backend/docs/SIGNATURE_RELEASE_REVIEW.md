# Signature release review — 12 November 2026

Reviewed backend PR #1 at 8f27c0a with companion web PR #1 at e61bedc.

## Corrections during review

- Allow read-only tracking users to request a realtime ticket. The request issues a connection credential and does not permit fleet writes; disabled tracking remains denied.
- Retain authenticated STOMP connections from existing mobile releases, which send an API access token in the `Authorization` native header. New web clients use short-lived socket tickets. Both credential paths verify signatures/expiry and current account/session state, then apply the same device ownership and delivery revocation checks. Older API tokens without a session-version claim use version zero, consistent with HTTP authentication. Anonymous clients remain rejected. Socket tickets still cannot authenticate HTTP API requests.

## Evidence and limits

- Selected regression plus the final security rerun: 108 tests across 29 classes, zero failures/errors. The final 21 security checks and Maven packaging passed after the compatibility changes.
- Flyway 9.22.3 applied V30–V32 and validated them on an isolated PostgreSQL 18.3 database seeded with the unchanged V1 users, V2 organisations and V24 fleet-record schemas. This checks the new migrations against their prerequisite tables; it is not a full production upgrade rehearsal. Production uses PostgreSQL 15.8/PostGIS and has not been contacted.
- Hibernate 6.4.4 validated the three new entity mappings against those migrated PostgreSQL tables. A saved report artifact was read through Hibernate and its `bytea` content matched the stored bytes.
- Deployment helper syntax and mocked build-failure, backup-failure, invalid-archive and healthy paths passed. It builds first, saves a private project database archive, checks the archive listing, replaces only the backend service with `--no-deps`, and waits for health. A listing check does not substitute for a restored backup rehearsal.
- No production migration, live hardware/AI/email test, or new browser verification was performed. Existing PR screenshots and browser results remain author-provided evidence. PostgreSQL projections, production-scale query plans and live integration checks remain release validation items.

## Deployment order

1. Merge the reviewed backend changes. Confirm the server is on the deployment repository's main branch with no local source conflicts.
2. In `/root/smarttrack-backend`, run `git pull --ff-only` and `bash deploy-signature-backend.sh`. It requires the existing project containers and environment. Allow enough disk space for a full project database archive; keep the backup private and move it to managed backup storage afterward.
3. Confirm backend health, migrations through V32, login, read-only ticket issuance, tenant-isolated reports and the existing mobile app. Check current WebSocket clients: the old web release uses anonymous STOMP and may temporarily fall back to polling until the paired UI is deployed. Do not relax anonymous authorization to hide this transition.
4. Merge web PR #1 and check its Vercel production release, login, live tracking, report controls and mobile-width layouts.

The helper does not restart PostgreSQL or other Docker projects. If startup fails, retain the archive and inspect only SmartTrack backend logs. Do not automatically restore the database or repair Flyway history. Choose a rollback after checking migration state and any writes accepted since the backup.
