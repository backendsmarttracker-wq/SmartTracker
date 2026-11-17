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


## Current delivery checklist · 15 November 2026

- [x] Dashboard database aggregates, bounded mileage and scoped device cursor kernel.
- [x] Hierarchical account/user APIs, protected default account, root platform grants and ancestor session revocation.
- [x] Three-plan inventory, conserved delegation/slots, manual renewal and inactive-ancestor mutation checks.
- [x] Bounded, scoped and entitlement-checked History; batch Fuel sensor workspace.
- [x] Cursor-paged map objects and plan-specific enrichment; aggregate hub overview APIs.
- [x] Verify account/user creation, tenant delegation, suspension and platform grants after integration fixes; loaded map and hub overviews at 1366/390px in both themes. Full route/link acceptance remains below.
- [x] Wire canonical Work orders, Maintenance history/due reports, transactional audit and AI-created work guards.
- [x] Replace eager tenant/account choices with bounded server search; verify scope selection beyond the first page.
- [x] Apply current account/device/plan checks to STOMP telemetry, location, fuel, alerts and trip-bound driver scores, including asynchronous delivery and licence revocation tests.
- [x] Migrate Fuel/Video/SMS reports and client-facing AI tool/insight reads to canonical hierarchy and current device gates; bound synchronous sources and replace video analytics with SQL totals.
- [x] Replace background AI full-fleet scans with bounded committed batches, actual account ownership, complete event totals and current feature gates.
- [x] Add V49 transfer-time privacy for current measurements, legacy locations, report SMS and queued WebSocket frames while retaining raw history; verify rollback and old-job skipping.
- [x] Enforce Dashboard operational entitlements, specialised alert features and complete multi-tank totals.
- [ ] Finish the remaining legacy endpoint and full route/role/licence/action acceptance matrix; archival ownership UI is not implemented.
- [ ] Verify actual WebSocket transport/load, fan-out cost, cross-node invalidation and durable publication.
- [x] Complete shared work-order UI/search, native form/deletion dialogs and both-theme six-width browser acceptance.
- [x] Verify core HTTP boundaries for all seven base roles and anonymous denial across 219 protected API actions.
- [ ] Complete all other included hub routes/actions and full populated role/action acceptance.
- [x] Enforce account-tree vehicle limits on registration, bulk creation, transfers, type/detachment and quarantine approval with concurrent final-slot tests.
- [x] Reject vehicle-to-accessory conversion while sensors/cameras remain attached.
- [x] Add protected-root read-only licence conservation/provenance checks to Plans.
- [x] Implement finite-seat Trial access, root-configurable grace and opt-in automatic renewal from conserved same-plan stock; verify current approval and concurrent workers.
- [x] Implement packet commit acknowledgements, durable telemetry fingerprints, historical/live ordering, persisted trip stop state and ordered durable alert-rule jobs; verify local rollback/retry/concurrency.
- [x] Implement durable alert email with callback recovery, and idempotent single-attempt engine-command submission evidence; retain unconfirmed outcomes.
- [ ] Complete real provider/hardware/media/command/job acceptance and remaining operational delivery monitoring.
- [x] Adopt and regression-test the Boot 4.0.9 graph; runtime OSV scan reports zero findings across 181 dependencies. Jackson 3 migration remains technical debt.
- [ ] Confirm owner token rotation; execute migrations through V52 and query-plan/security checks on disposable PostgreSQL/PostGIS.
- [ ] New-server provisioning, provider/hardware acceptance and approved cutover. No current production access.

## Current delivery checklist · 13 November 2026

The latest owner instruction expands delivery across the existing hubs and prioritises Dashboard first. This checklist supersedes earlier styling-only and phase-order limits for necessary frontend/backend wiring. Work remains local; no new PRs or production connection. New-server rollout preparation is allowed; current production access remains excluded.

- [x] Add Dashboard database aggregates, tenant validation and bounded mileage/search APIs.
- [x] Add protected SmartTracker default fleet ownership, preserving existing customer assignments.
- [x] Align new password creation with a 15-character minimum; retain the current BCrypt UTF-8 byte limit.
- [x] Implement the three-plan catalogue and audited licence seat inventory, delegation, assignment, renewal, release and revocation.
- [x] Connect licence Inventory, Device consumption and Plans tabs; verify creation/assignment/renewal in an isolated browser preview.
- [ ] Complete licence gates across all device features, reports, AI and realtime paths; verify PostgreSQL migrations and concurrency.
- [ ] Complete Control Center and account hierarchy routes, including real child organisations and delegated platform boundaries.
- [ ] Complete Live Map, History, trips and replay wiring with bounded requests and consistent return links.
- [ ] Verify ingestion authentication, validation, deduplication, durable persistence, trip/mileage and live-delivery order.
- [ ] Verify fuel conversion/calibration, anomaly rules, alerts, durable delivery, retries and authenticated provider callbacks.
- [ ] Verify video streams, media permissions, command safety, clip/evidence lifecycle and driver scoring.
- [ ] Complete Maintenance records, work orders, schedules, parts/documents and background job behaviour.
- [ ] Complete Reports queries, exports, scheduling, automated delivery and failure recovery.
- [ ] Complete Settings, Support and included Admin pages; exclude backups and payment gateway work.
- [ ] Add bounded scoped caching, request deduplication, cursor paging where applicable, visibility-aware polling and deferred heavy panels.
- [ ] Measure first load/navigation/API payloads and query behaviour; do not borrow performance figures or claim unmeasured parity.
- [ ] Verify 1440/1366/1024/768/390/360 widths, both themes, keyboard access, validation, tables and loading/empty/error states.
- [ ] Refine UI alongside every hub: standard dropdown/combobox behaviour, sensible modal widths and body scrolling, clear labels, balanced card typography, consistent heroes/tabs/actions, focus management and phone-friendly controls. Replace large eager selectors with bounded searchable choices; retain native selects where they are appropriate.
- [ ] Complete security regression, migration/privilege tests and the deployment runbook for a fresh approved environment.
- [ ] Keep implementation handoff, start page, endpoint matrix and per-area verification report current.

UI follow-up findings from the current review: account creation/detail still has legacy fixed colours and needs shared forms; hub overview metrics must use scoped aggregates rather than the first loaded page; Fuel Monitoring still needs a batch reading endpoint and fuel-only role coverage; History/replay needs complete cancellation and stale-result guards when account scope changes. Keep these open until their API and browser checks pass. The shared picker, ledger dialog sizing and History theme work are partial progress on the UI acceptance item, not closure of every page.

All pipelines must bind account/device scope, use explicit units and timestamps, preserve idempotency, bound memory/payloads, handle retries without duplicating effects, and expose useful failures. Real hardware, provider contracts and new-server checks must be listed separately when unavailable. Root operational fleets consume licences; a platform role never grants free device entitlement. Catalogue: Basic + AI, Video + AI, Advanced + AI only.

Owner scope update, 13 November 2026: explicitly implement protected root superadmin → delegated platform admins → tenant accounts → tenant subaccounts, including child account trees, account-specific users and profiles. Licence catalogue, inventory, descendant delegation, device slots, lifecycle and server enforcement are required. See docs/ACCOUNT_AND_LICENCE_ARCHITECTURE.md for boundaries and acceptance. This supersedes the earlier exclusion of hierarchical licence delegation; financial billing remains out of scope. Further delivery stays local, with no additional PRs, per the owner's latest instruction.

Updated 13 November 2026. Source baseline: backend incoming mobile/ticket compatibility commit reviewed and fast-forwarded, then current main reconciled; web current main reconciled. Work is delivered as small dependent PRs. Existing published UI/API PRs are not rewritten.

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
