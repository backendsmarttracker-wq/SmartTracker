# Smart Tracker remediation plan

## Production prompt review · 16 November 2026 (integration update)

The production prompt is still unfinished. This review supersedes the earlier 16 November table. Status terms: **tested** = executed local evidence exists (embedded-database suite and/or browser); **CI-pending** = implemented with PostgreSQL-only tests that first execute in the next CI run; **partial** = some requirement remains; **open** = not implemented; **external** = needs the VPS, restored data, provider credentials or hardware. No production server was accessed.

### Verification baseline

- Independently confirmed CI run 43822005876 for `1688ab7`: all seven jobs passed; downloaded evidence shows 534 backend tests, 0 failures, 0 errors, 0 skips.
- Independent browser reproduction of `1688ab7`: 56/57 at first because a local, unread environment file was baked into the local build; with explicit public configuration the integrated revision passed **57/57 checks, 48 views at 1440/1366/1024/768/390/360 px in both themes, 0 console errors, 0 page errors**, plus **4/4 new workflow checks** (web/docs/verification/ui-acceptance-2026-11-16-integration.json).
- Integrated local backend suite: **639 tests, 0 failures, 0 errors, 13 skipped**. All 13 skips are PostgreSQL/PostGIS cases (new V53–V60 constraint, timezone, archive, command, queue and role cases included) that execute only in CI. Web: strict lint clean, TypeScript clean, 25/25 unit tests, production build 157/157 pages.
- Note: the local test profile requires `TRACKPRO_TEST_JWT_SECRET` (random Base64, 32 bytes); without it 25 context-loading tests error.

### Tracking reliability and UI scope

| Item | Status | Evidence / remaining |
|---|---|---|
| S1 MQTT commit acknowledgement and fuel identity | Tested · CI-pending (V53) | Storage/transaction failures are rethrown so the broker redelivers; malformed or unregistered input is acknowledged; a message failing 10 deliveries is released. Positions without a device timestamp are rejected; fuel samples require device time and carry a unique ingest key. MqttIngressSecurityTest, TelemetryIngestReliabilityTest. Behaviour change: MQTT devices must send `ts`. |
| S2 mixed-validity packet progress | Tested | Each record commits separately; invalid records are counted in bounded `telemetry_rejections`; ACK after all valid records commit; unregistered trackers and storage failures receive no ACK. Buffer-drain regression with real handler and database. Cost: Teltonika commit-to-ACK p95 rose locally (see P9). |
| S3 event-time latest state and GPS validity | Tested | Latest reads order by event time with id tie-break; GT06 positioned bit and Teltonika zero-satellite/0,0 mark invalid fixes, which never become the latest position; heartbeats cannot demote real fixes; GPS-loss rule fires for TCP devices. `DeviceControlService` still orders its motion-interlock read by receipt time (follow-up). |
| S4 durable alert jobs | Tested · CI-pending (V54) | Dedicated `telemetry_alert_jobs` queue, per-tracker head claim with SKIP LOCKED and leases, exponential backoff, DEAD after 8 attempts (no longer blocks the tracker), irrelevant heartbeats create no job, backlog counters for monitoring. Retention keeps events with queued jobs. |
| S5 command dispatch safety | Tested · CI-pending (V55) | Idempotency-Key required (400 otherwise) for immobilise/mobilise and the camera relay; stored outcome returned before the interlock on retry; device row locked and ownership/SIM/scope/licence re-verified immediately before dispatch; stale SUBMITTING attempts swept to UNCONFIRMED and never replayed; SMS audit written before provider I/O. Password re-authentication (single-use, 120 s, user+device+action) required by default. Correct-password control path runs against real Redis in the performance workflow. |
| S6 activation correlation | Tested | Replies accepted only from the device's current SIM while PENDING; Redis correlation cleared on SIM change and transfer; manual checks timestamp attempts; timeout scheduler uses conditional claims (multi-instance safe in design; multi-instance not executed). |
| S7 Trial and time boundaries | Tested · CI-pending (V57) | One operational-status rule (Active or Trial) for writes, scope and licensing; licence instants are timestamptz; JVM, JDBC and container pinned to UTC; exact-expiry and London DST tests (H2 cannot reproduce the old PostgreSQL defect — the V57 PostgreSQL case is the real proof). |
| S8 automatic renewal safety | Tested | No renewal beyond grace + 1 day; attempt markers commit independently with 15-minute backoff; packs locked in ascending id order; root cannot move one tenant's stock to an unrelated tenant. Deadlock test is timing-based. |
| S9 transfer privacy | Tested · CI-pending | Camera command history and files bounded by ownership time; insight detail/acknowledge require the insight's own organisation in scope; retained MQTT telemetry cleared, activation keys and camera upload grants revoked after transfer; voltage cache keyed by transfer boundary. |
| S10 archive devices | Tested · CI-pending (V58) | Delete paths archive (licence released, history kept, IMEI reusable via live-only unique indexes); archived devices excluded from scope, capacity, licensing and lists; vehicles with attached accessories must be cleared first. No restore path; archived history only via trusted reporting. API role no longer holds DELETE on devices. |
| S11 gateway hardening | Implemented · CI-pending / external | Protocol allow-list, 900/600 s timeouts, unknown-device throttling, log rotation, heap cap, own database/role, 30-day position retention and connection watchdog in deploy/. Installed models and hardware proof remain owner inputs. |
| S12 web workflows | Tested (browser subset) | Device edit/archive with shared dialog and capability gating; motion/connectivity toggle with fleet-wide snapshot counts; single theme control; password-confirmed controls; native prompts replaced; server-paged ledger/record lists (search hidden where the backend lacks it; tenant narrowing still per page); unused proxies removed; one support address; accessible login heading. |
| Additional guards | Tested | Alert acknowledgement requires device management; calibration deletion re-checks the linked device's scope; administrators (root included) cannot change their own account's status. |

### Performance scope

| Item | Status | Evidence / remaining |
|---|---|---|
| P1 scoped realtime fan-out | Tested · CI-measured | Per-message database authorisation removed: each viewer's delivery decision is reused for at most 5 s (TRACKPRO_REALTIME_AUTH_CACHE), connect/subscribe are always fresh, and the capture-time boundary is applied per message. Global topics are still filtered in memory per viewer; per-account channels remain an option if viewer counts grow. |
| P2 latest-state table | Tested · CI-verified | V61 `device_latest_state`, maintained in the ingest transaction under the per-device lock with (event_time, received_at, id) ordering; late buffered reports never overwrite newer captures. Dashboard totals read it. Live map and AI still read history. |
| P3 server reverse geocoding | Tested (unit) · CI-pending (V59) | Browser Mapbox geocoding removed; server endpoint rounds to ~11 m, caches in Redis and database, rate-limits and times out provider calls; disabled when no server token is configured. Real provider untested. |
| P4 keysets | Partial | Every list read is now bounded (per-device alerts capped at 200 like the fleet list; location history 10,000; fuel history 5,000). Telemetry history still uses offset paging; admin map loads the full platform fleet (root only). |
| P5 N+1 removal | Partial | Per-row voltage lookup removed; other per-row lookups not yet audited with query counts. |
| P6 Redis read caches | Partial | No change in this checkpoint. |
| P7 PostgreSQL workload and pool | Measured in CI · ingest budgets met · API p95 not met | Run 44037701558: API p50 18 ms / p95 473 ms (budget 300 ms), ACK p95 487 ms, 0 rejected ingest tasks, ingest-to-screen p50 0.59 s / p95 2.3 s. Ingest bulkhead (pool minus TRACKPRO_DB_RESERVED_CONNECTIONS) and bounded dashboard cache. Live-map p95 is the remaining cost. |
| P8 web delivery budget | Partial | Duplicate-request assertions exist for History only. |
| P9 measured capacity | Tooling ready · external | `tools/load` simulator (GT06 + Teltonika Codec 8 with valid checksums), k6 API profile and STOMP ingest-to-screen probe. Local embedded-database runs validated the tools only: Teltonika commit-to-ACK p95 151 ms before and 457 ms after per-record commits at ~92 records/s; API figures from the embedded preview are invalid as performance evidence because that schema lacks the migration indexes. The 4 GB server measurement needs the VPS. |

### Database and operations scope

| Item | Status | Evidence / remaining |
|---|---|---|
| D1/D2 migration chain and migration-backed profile | Tested in CI to V52 · CI-pending V53–V60 | Version assertion now derives the newest committed migration. |
| D3 partitioning/retention | Partial | V60 BRIN index (concurrent), bounded opt-in retention keeping queued jobs and each device's newest row; monthly partitioning is a rehearsed maintenance-window script (deploy/db) that refuses to run while the V54 foreign key exists — owner decision needed. |
| D4 migration rehearsal | External | Requires an owner-supplied export and staging. |
| D5 non-blocking index deployment | Implemented | deploy.sh refuses pending V45/V46/V48 on large telemetry tables without an explicit maintenance flag. |
| D6 audit-role completion | Implemented · CI-pending | DELETE granted only on an explicit allow-list; audit/ledger tables and devices are not deletable by the API; future tables receive no DELETE by default. UPDATE remains where code legitimately updates status. |
| D7 4 GB tuning | Implemented · CI-pending | deploy/postgres/postgresql.conf and Redis config; validated only by the CI deploy-config job. |
| D8 backups and restore | Implemented · external | Nightly dumps, WAL archiving, verified off-server upload, 30 daily + 12 monthly retention, restore drill into a scratch database, failure alerts. Needs a bucket and the server. |
| D9 gateway database | Implemented · external | Separate database/role and retention job; deployment proof needs the server. |
| D10 embedded database / JSON mapper | Tested | Unchanged. |

### Server, monitoring and release

- **Prepared:** migration-only release command (`java -jar app.jar migrate`; the API no longer needs migration credentials), deploy/compose.yml with memory caps and non-root services, nginx with TLS/ACME bootstrap, CGNAT-friendly limits, safe logs and same-origin `/ws/`, host hardening and firewall guard (incl. DOCKER-USER), Hostinger firewall rules, deploy.sh with migration guard and image rollback, backups, monitoring checks and alert delivery, RUNBOOKS.md, and a CI `deploy-config` job gating image publication.
- **Not validated anywhere yet:** harden.sh/firewall-guard on Ubuntu 24.04, deploy.sh end to end with rollback, backups against a real provider, nginx read-only runtime. Third-party images pinned by version, not digest. External uptime checks not included.
- **Owner inputs:** VPS host and named sudo account, SSH port, DNS (app./api./gps.), fresh secrets, backup bucket, alert destination, retention period, installed device models, AI provider and spend cap, map-token rotation.
- **Phase 6 acceptance remains open:** restored-data staging, hardware commissioning, full populated route × role × account × object × licence matrix, measured 4 GB capacity and cutover. Do not describe this checkpoint as production readiness.

## Publication checkpoint · 16 November 2026

- Publishing destination: backendsmarttracker-wq/SmartTracker, with backend/ and web/ components and a fresh repository history. Local source checkouts remain intact. No pull request or production deployment is part of this checkpoint.
- Backend: corrected the Boot Jackson 2 BOM property, verified the HTTP converter uses the pinned mapper, and made H2 test-only. Embedded regression: 525 passed, zero failures/errors; 8 PostgreSQL/PostGIS cases skipped locally by owner choice. Added migration-backed ORM validation and V33/V37/V39/V40/V52 constraint tests; the CI evidence gate requires all database checks to execute without skips. Remote database acceptance is not yet established.
- Web: removed legacy lint-warning exceptions; full-source strict lint, TypeScript, 22 unit tests and production standalone build pass. Added an unprivileged standalone Docker runtime. AI history is keyed by account/permissions/scope; camera events and map tabs are keyed by selection; remote-tab requests abort on change and avoid overlapping polls; History links initialise and update through client navigation. Latest state changes still require browser acceptance.
- Documentation: updated the route/behaviour contract and synced Start Here. Source scan reports no excluded system names or previous publishing identity; a fully redacted Gitleaks scan reports no leaks in the publishing copy.
- This is an initial source/CI publication checkpoint, not completed production remediation. The expanded production scope still includes ingestion quarantine and ordering, durable command/activation refinements, licence edge cases, archive/privacy checks, performance/data-layer work, real-provider/hardware acceptance, restored staging and measured 4 GB capacity. New-server host and named sudo access have not been provided; no current production access is permitted.


Latest implementation evidence: REMEDIATION-REPORT.md, 15 November checkpoint. Backend Boot 4 migration, V49 capture-time privacy, Dashboard entitlement/multi-tank fixes and bounded canonical legacy location/notification paths are implemented. Complete role/action, lifecycle/provider and PostgreSQL/new-server gates remain open.

Latest implementation evidence: REMEDIATION-REPORT.md, 15 November checkpoint. Backend Boot 4 migration, V49 capture-time privacy, Dashboard entitlement/multi-tank fixes and bounded canonical legacy location/notification paths are implemented. Complete role/action, lifecycle/provider and PostgreSQL/new-server gates remain open.

Maintenance follow-up: shared work orders and Maintenance report scope, bounded tenant search, AI-created work guards and native dialogs are implemented. The backend current checklist records remaining Video/Fuel report, broader AI/realtime, lifecycle and pipeline work. Latest Maintenance follow-up: the full backend suite ran 451 tests with zero failures/errors and two external database checks skipped. All 22 web tests and the production frontend build passed. Targeted changed-file lint passed without errors or warnings. Browser work-order create/edit/detail/delete, server status/search, selection beyond the first 20 accounts, and dialogs at 1440/1366/1024/768/390/360px passed in light/dark with no page overflow or uncaught JavaScript errors. Provider map traffic was blocked. PostgreSQL plans/migrations, hardware/provider operation, all remaining hubs/gates and production rollout remain unverified.

14 November checkpoint: scoped account/user management, root platform grants, tenant licence workspace, batch Fuel, scoped cursor map and aggregate hub overviews are implemented locally. Browser hierarchy/licensing checks and loaded map/hub views at 1366/390px in both themes passed after integration fixes; full route acceptance remains incomplete. The backend plan's current delivery checklist lists remaining endpoint migrations, feature gates and pipeline acceptance. No item is closed by a sample HTML screenshot alone.

Latest delivery scope, 13 November 2026: complete the existing hubs in order starting with Dashboard, including real frontend/backend contracts and pipeline acceptance. The detailed checklist lives in the backend REMEDIATION-PLAN.md. Performance, mobile layouts, both themes, security boundaries and failure recovery are part of each hub's acceptance. No new PRs or production connections. Backups and payment gateway remain excluded; the licence catalogue contains Basic + AI, Video + AI and Advanced + AI only.

Owner scope update, 13 November 2026: explicitly implement protected root superadmin → delegated platform admins → tenant accounts → tenant subaccounts, including child account trees, account-specific users and profiles. Licence catalogue, inventory, descendant delegation, device slots, lifecycle and server enforcement are required. The backend docs/ACCOUNT_AND_LICENCE_ARCHITECTURE.md defines the contract. This supersedes the earlier exclusion of hierarchical licence delegation; financial billing remains out of scope. Further delivery stays local, with no additional PRs, per the owner's latest instruction.

Updated 13 November 2026. Source baseline: backend incoming mobile/ticket compatibility commit reviewed and fast-forwarded, then current main reconciled; web current main reconciled. Current delivery stays local; no new PRs or pushes. Existing published UI/API PRs are not rewritten.

## Operating boundaries

Only Smart Tracker evidence is used. Never access the current production host, database or broker; never run deployment scripts. New-server work is prepared as scripts/runbooks and tested only on disposable local/CI resources. No Go/new database/redesign/Flutter implementation. Private notes and excluded files remain unedited and untracked. Commit/push identity is backendsmarttracker-wq. No raw secrets in output, reports or PRs.

## Finding to PR and acceptance mapping

The PR column is the planned review theme, not a claim that a PR or fix already exists. Detailed status and actual links are recorded in REMEDIATION-REPORT.md. Phase 2 starts only after Phase 1 code/test checks are complete; owner secret rotation and physical/server acceptance remain explicitly external.

| Finding | Phase | Planned PR | Work | Test and acceptance |
|---|---|---|---|---|
| P1A-1 | 1 | Configuration security | Secret fallbacks and missing provider credentials | Startup rejection matrix; no value in errors |
| P1A-2 | 1 | Configuration security | JWT key strength, key ID and overlap rotation | Weak/unknown/old/new key and purpose tests |
| P1A-3 | 1 | Owner provisioning | Remove restart-created owner; one-time password-stdin command; isolated preview | Existing-owner refusal, concurrent creation, no-prod preview tests |
| P1A-4 | 1 | Database roles | Separate migration, application, reporting and gateway credentials | Disposable PostGIS privilege and migration checks |
| P1A-5 | 1 | Callback security | Provider signature, timestamp, replay, limits and parsing | Unsigned/tampered/replayed/oversized requests rejected |
| P1A-6 | 1 | Configuration documentation | Setup samples unmistakably placeholders | Tracked-file scan |
| P1B-1 | 1 | Web scanning | Public map token owner rotation and full-history scanner baseline | Redacted gitleaks results; owner rotation pending |
| P1B-2 | 1 | Web environment | NEXT_PUBLIC audit; server-only secret boundaries | Environment inventory and client bundle assertions |
| P1B-3 | 1 | Web sessions | One middleware; cookies, persistence, CSRF, logout/refresh and admin enforcement | Cross-origin write and authenticated role tests |
| P1B-4 | 1 | Web headers | CSP, HSTS, framing, referrer and permissions | Header/CSP production-build checks |
| P1C-1 | 1 | Realtime authorization | Reconcile existing ticket/mobile access; scoped destinations, allow-listed origins and revoke | Cross-tenant subscribe/delivery tests; mobile compatibility |
| P1C-2 | 1 | Scorecard authorization | Tenant-scoped scorecards | Foreign org/device/driver reads rejected |
| P1C-3 | 1 | Tenant boundary | Central default-deny context and all endpoint-family access matrix | Route × role × object regression coverage |
| P1C-4 | 1 | Role policy | Root-only admin policy versus method annotations | Root/admin/viewer matrix tests |
| P1C-5 | 1 | CORS | Explicit environment allow-list; no wildcard preview origins | Allowed and foreign Origin checks |
| P1C-6 | 1 | Authentication | Redis rate limits/progressive lockout, append-only audit, BCrypt, refresh reuse | Login/refresh abuse, family replay and audit tests |
| P1D-1 | 1 | Broker security | Authenticated MQTT, per-client ACL, private plaintext, internet TLS | Disposable broker anonymous/foreign topic/TLS tests |
| P1D-2 | 1 | Device identity | Unknown-device quarantine, approval and creation limits | No tenant visibility or organisation binding before approval |
| P1D-3 | 1 | Decoder security | CRC, bounds, frame/rate limits, timeouts and fuzzing | Corrupt/truncated/random protocol frames and disconnect checks |
| P1D-4 | 1 | Gateway isolation | Loopback gateway API, separate credentials/database role | Compose exposure and privilege checks; hardware pending |
| P1E-1 | 1 | Security CI | PR/main test, secret, dependency and image gates | Green GitHub checks; isolated PostgreSQL/PostGIS |
| P1E-2 | 1 | Dependency automation | Dependabot for application/actions/images | Configuration validation |
| P1E-3 | 1 | Dependency remediation | Resolve safe high/critical upgrades; document blocked upgrades | Redacted advisory report and regression suite |
| P2-1 | 2 | Clone hygiene | No tracked runtime env/keys/dumps/logs/models/IDE/OS artifacts | Fresh-clone tracked-file audit; no history rewrite |
| P2-2 | 2 | Environment templates | Complete commented per-unit templates; remove confirmed orphans | Source/hand-over variable-name reconciliation |
| P2-3 | 2 | CI images | Dockerignore, non-root digest-pinned healthchecked image, SHA-tag GHCR build | CI build/image scan/runtime UID checks |
| P2-4 | 2 | Deployment templates | No server builds/git pulls; private secret files and template runbooks | Compose config, shell syntax and mock release tests |
| P2-5 | 2 | Security documentation | SECURITY and local/release READMEs | Documented secret handling and rotation reviewed |
| P3A-1 | 3 | VPS hardening | Named key-only account, updates, bans, sync, swap and logs | Container/VM dry run; to confirm on new server |
| P3A-2 | 3 | Firewall | Provider + host deny rules; Docker exposure controls; confirmed device ports | Offline rules tests; to confirm on new server |
| P3A-3 | 3 | Runtime isolation | Resource budgets, health and optional AI independence | Compose/runtime tests |
| P3A-4 | 3 | TLS operations | Automatic renewal and expiry alerts | Configuration/dry-run checks; server validation pending |
| P3A-5 | 3 | Database recovery | Roles, timeouts, statistics, encrypted off-server backups and weekly restores | Disposable PostgreSQL restore rehearsal; owner storage pending |
| P3A-6 | 3 | Monitoring | Health/device silence, capacity, restarts, backup age and cert expiry | Synthetic failure and alert receiver tests |
| P3A-7 | 3 | Release workflow | Backup gate, pull, owner migration, graceful start, health and rollback record | Mock + disposable stack release/rollback tests |
| P3A-8 | 3 | Cutover | DNS/IP inventory, batch re-point, data sync, parallel run and rollback | Operator read-only evidence only; physical devices pending |
| P3A-9 | 3 | Migration lineage | Canonical deployment V1–V32 and explicit divergent-history handling | Fresh PostGIS forward migration; no blanket repair |
| P3B-1 | 3 | Live map | Bulk latest/current-state preserving communication versus position | Same-data before/after test; targets not unmeasured claims |
| P3B-2 | 3 | Bounded APIs | Caps, required history range, keyset paging, SQL scope; no in-memory paging | Endpoint boundary and cursor consistency tests |
| P3B-3 | 3 | Ingestion | Ordered bounded offload, cache isolation, commit-only delivery, dedup, late data and ACK/ignition | Protocol fixtures, crash/retry tests; model hardware pending |
| P3B-4 | 3 | Database stability | Query timeouts/plans/indexes, monthly partitions, retention and raw-payload policy | Synthetic-scale PostgreSQL EXPLAIN and migration tests |
| P3B-5 | 3 | Alert lifecycle | Dedup/auto-close/reversible historical backlog treatment and real scoped delivery | Idempotency/preference/provider mock tests; no live backlog writes |
| P3B-6 | 3 | Scheduler | Sized scheduling pool, leader locks, deadlines and metrics | Two-instance lock/retry tests |
| P3B-7 | 3 | Trip correctness | Stationary completion and actual assignment | Fresh stationary and assignment regressions |
| P3B-8 | 3 | Licence limits | Vehicle slots, expiry/grace and allocation audit | Concurrent allocation and boundary/expiry tests |
| P3B-9 | 3 | Contracts | Web/API compatibility, unavailable paths and executable OpenAPI | CI spec/contract validation; mobile changes listed only |

## Handover finding reconciliation

| Finding | Mapping / qualification |
|---|---|
| ST-01 pool/startup incident | P3A-9/P3B-1/P3B-4. Existing V29 correction is in baseline; live recovery is not confirmed. |
| ST-02 migration divergence | P3A-9. Use standalone deployment lineage; do not import the separate monorepo or repair conflicting history. |
| ST-03 web/API drift | P3B-9. Existing reports/ledger APIs in merged UI/API work need a current executable matrix. |
| ST-04 broker/realtime | P1C-1/P1C-5/P1D-1. Existing CONNECT/delivery authorization and socket tickets are partially implemented; preserve authenticated mobile behavior. |
| ST-05 decoder integrity | P1D-3/P3B-3. Hardware support labels are not protocol certification. |
| ST-06 history date range | P3B-2. Range-aware query already exists in current TelemetryController; prove current behavior rather than duplicate it. |
| ST-07 backups/rollback | P3A-5/P3A-7. Historical helper backup listing is not a restored-backup rehearsal. |
| ST-08 hardware | P1D-3/P3B-3 plus commissioning checklist; to confirm with physical devices. |
| ST-09 ingestion/delivery | P3B-3/P3B-6. MQTT has bounded after-commit best effort; STOMP/cache/order need review. |
| ST-10 contracts/tests | P1C-3/P1E-1/P3B-9. Full old test suite is not assumed safe; isolate all database initialization. |
| ST-11 retention/operations | P3A-4/P3A-5/P3A-6/P3B-4. Absence of evidence is not proof that no owner-managed backups exist. |

## Evidence qualifications and exclusions

Historical fleet/alert timings and counts are dated observations, not newly measured production facts. The alert backlog treatment must be dry-run, rule-scoped and reversible, not a hard-coded mass update. The global API role policy remains root-only until explicitly changed by a reviewed role matrix. Fresh new-server secrets must be generated independently; no current-server credentials are copied. Plan limits are MVP scope; payment collection/reseller hierarchy are next phase. H2 results never substitute for PostgreSQL/PostGIS migration/plan evidence.

## Rollback and environment changes

Every PR documents new/removed variables and its own rollback decision. Removing insecure defaults may intentionally prevent startup until required variables are supplied. Do not roll back by restoring known/sample credentials. Migrations are additive/forward-reviewed; no destructive schema repair or live data modification is authorized.
