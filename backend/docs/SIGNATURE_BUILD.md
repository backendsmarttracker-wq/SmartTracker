# Signature workspace API changes

The companion frontend provides the shared Smart Tracker frame, scoped workspaces, Support, reports, schedules and connected operational forms. This branch adds the server behavior required by those views.

## Changed areas

- Support contacts: authenticated reads and root-only versioned settings; migration V30.
- Workspace access: current database roles, module policies, session revocation, root recovery and access profiles; migration V31. Realtime uses short-lived connection tickets and checks current permissions on outgoing messages.
- Fleet reads: consistent root/tenant/personal access across live objects, inventory, drivers, telemetry, mileage and replay. New devices inherit their owner's organisation.
- AI: selected tenant scope narrows permitted devices, tools, insights, conversation contexts and confirmed actions. External model output has not been verified.
- Operations: validated, authorized records for twelve operational modules; Fuel/Video policies feed ingestion. Storage and provider usage records are configuration only.
- Reports and Trips: scoped calculations, strict periods, CSV/XLSX exports, report cache invalidation and recorded mileage. Maintenance attention excludes completed work.
- Automated delivery: persisted schedules, timezone/calendar validation, idempotent queued execution, immutable downloadable artifacts and in-app/configured email delivery; migration V32.
- Fleet ledgers: scoped list/create/update/delete for Vendors, Expenses, Documents, Consigners, E-lock and Tyres, explicit relationship identifiers, and authorized document file downloads. Profile supports a real display-name save.

## Validation

The final selected regression run passes 100 tests across 24 classes, including scope, module permissions, realtime authorization, schedules, report exports, policy ingestion and ledger ownership. Additional SQL tests and real local API/browser checks were run against isolated H2 databases. The full legacy test suite was not run because some older integration profiles use destructive schema initialization or external service defaults.

Production PostgreSQL migrations V30–V32 have not been executed. No deployment, hardware commands, external AI, email/SMS, camera delivery or production credentials were tested. PostgreSQL projection behavior and query plans still need staging validation. Large-fleet AI/insight limits, licence lifecycle APIs, broader settings and retention enforcement remain follow-up work.

## Local preview

Run `./start-local-preview.ps1` in PowerShell. It binds to `127.0.0.1:8089`, uses the ignored local H2 file database, disables Flyway and external integrations, and leaves production configuration unchanged. It is a development-only profile. Set `SMARTTRACKER_PREVIEW_PASSWORD` to override the local preview seed password before starting it.
