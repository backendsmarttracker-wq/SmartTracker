# Smart Tracker remediation plan

## Production prompt review · 16 November 2026

The full production prompt is unfinished. VPS access is needed for deployment and measured server acceptance, but several required code and tooling changes can still be completed beforehand. This table supersedes older broad completion statements. A passing test suite proves its covered scenarios, not every requirement in this scope.

Status terms: **tested** means executed evidence exists; **partial/static** means some implementation exists but the complete requirement has not passed acceptance; **open** means required implementation remains; **external** means execution requires owner inputs, infrastructure or hardware. No existing production server was accessed.

### Repository and database verification

- Both components are published in the owner-provided private repository, using the new account and fresh history. Source and full-history secret/reference scans passed. No pull request was opened.
- CI revision `3cb8478` passed all seven jobs: web acceptance, both dependency gates, secret scanning, backend/PostGIS acceptance, and both image build/scan/publication jobs. Backend evidence: **533 tests, zero failures, zero errors, zero skips**. The eight previously skipped database cases now execute in CI.
- The migration-backed profile uses Flyway plus ORM schema validation; V33/V37/V39/V40/V52 constraint cases and restricted-role/PostGIS checks passed on disposable PostgreSQL/PostGIS.
- H2 is absent from the packaged runtime; the HTTP converter regression verifies the corrected Jackson 2 pin. The existing V13 extension-comment compatibility correction requires an explicit staging checksum review for previously migrated/restored databases; see docs/DATABASE_ROLES.md. No automatic repair is performed.
- Branch-protection/release policy still needs explicit configuration/review. The current image-publication gates work; passing them does not perform a server deployment.

### Tracking reliability and UI scope

| Item | Status | Specific remaining requirement / evidence |
|---|---|---|
| S1 MQTT commit acknowledgement and fuel identity | Partial/static | MQTT GPS/fuel/camera callbacks still catch and log failures; fuel callback does not supply device capture time/idempotency identity. TCP commit-ack tests do not establish MQTT behaviour. See telemetry/MqttInboundListener.java. |
| S2 mixed-validity packet progress | Open | ingestPacket is still atomic and rejects a packet when any record fails. Per-record quarantine with committed valid siblings and the buffer-stall regression remain. See telemetry/TelemetryService.java and telemetry/netty/TelemetryFrameHandler.java. |
| S3 event-time latest state and GPS validity | Partial/static | Some latest/history consumers still query received_at; full GT06 validity/Teltonika zero-satellite handling and heartbeat-versus-fix ordering remain. See TelemetryController, LiveTrackingController and decoder classes. |
| S4 durable alert jobs | Partial/static | Durable ordered jobs exist and have tests. Jobs still claim one row per transaction and retry without a terminal dead-letter state; heartbeat exclusion and poison-job progress remain. See telemetry/TelemetryAlertJobs.java. |
| S5 command dispatch safety | Partial/static | Durable idempotency claims exist. Controller keys are still optional; camera relay propagation, final locked ownership/SIM check, stale-SUBMITTING recovery and pre-I/O SMS audit completion remain. See DeviceController and service/DeviceCommandLedger.java. |
| S6 activation correlation | Partial/static | Post-commit activation exists. Reply handler still accepts no sender argument or explicit PENDING precondition; SIM/transfer Redis invalidation and multi-instance timeout acceptance remain. See sms/DeviceActivationService.java. |
| S7 Trial and time boundaries | Partial/static | Licence trial/grace policies exist, but FleetCapacity, DeviceScope write selection, MaintenanceWorkspaceService and AdminDeviceService still have Active-only checks. Licence timestamptz/JVM/container UTC and DST/boundary coverage remain. |
| S8 automatic renewal safety | Partial/static | Approval and stock conservation have tests. Expiry-age lower bound, independently committed attempt markers and crossed-pack lock ordering remain. See licensing/LicenceLifecycle.java and LicenceGateway.java. |
| S9 transfer privacy | Partial/static | V49 boundaries and realtime transfer checks have tests. Complete camera command/file ownership, voltage-cache invalidation, insight ownership and retained-MQTT clearing acceptance remain. |
| S10 archive devices | Open | User/admin delete paths still call repository deletion. Archive state, history preservation and archive UI are required. See DeviceService and AdminDeviceService. |
| S11 gateway hardening | Open | Existing gateway configuration is insufficient: installed-model allow-list, 900/600 timeouts, throttling, log/nofile/heap controls, retention and watchdog remain. Installed-model details are an owner input for final configuration and hardware proof. |
| S12 web workflows | Partial/static | Shared UI and paging improvements exist. Device edit/delete capability wiring, fleet-wide motion/connectivity counts, password-confirmed engine controls, remaining native confirms, residual list paging/proxies/support/login accessibility acceptance remain. See app/devices/page.tsx and API routes. |
| Additional write/scope guards | Partial/static | Explicit acceptance for alert acknowledgement, self-account suspension prevention and calibration deletion's linked-device scope remains; calibration deletion currently reloads the referenced device without repeating its device scope check. |

### Performance scope

| Item | Status | Specific remaining requirement / evidence |
|---|---|---|
| P1 scoped realtime fan-out | Partial/static | Subscription/delivery security has tests, but global telemetry/alert topics remain. Per-account/device delivery with invalidated cached authorisation and no database query per message is unfinished. |
| P2 transactionally maintained latest-state table | Open | No device_latest_state migration/table or complete map/dashboard/AI adoption is present. |
| P3 server reverse geocoding | Open | Browser Mapbox reverse-geocoding calls remain in app/devices/page.tsx. Server Redis+database cache, rounding/rate limits and selected/displayed-only work remain. |
| P4 keysets everywhere required | Partial/static | Device directory/live objects have cursors. Telemetry alert path still uses Pageable.unpaged and AdminMapService still uses findAll; complete history/alerts/admin-map keysets remain. |
| P5 hot-path N+1 removal | Partial/static | Aggregates and batch enrichment exist. Remaining per-row voltage/org/owner lookups require removal and query-count/query-plan acceptance. |
| P6 scoped Redis read caches | Partial/static | Client memory read reuse and some backend caches exist. Complete session/me/directory/settings Redis invalidation across permission, scope, transfer and session changes is unproved/unfinished. |
| P7 PostGIS workload and pool sizing | Open | Small-fixture migration/role CI passes. The 1,000-device/30-day workload, EXPLAIN ANALYZE/BUFFERS evidence and index fixes are missing; production pool default is still 30 rather than the specified 10–12. |
| P8 web delivery budget | Partial/static | Standalone images and scoped read reuse exist. Browser History checks assert one playback request; complete per-page duplicate-request assertions, compression/cache audit, bundle budget and deferred-panel acceptance remain. |
| P9 measured capacity | Open + external | Protocol/API/WebSocket simulator tooling remains; real 4 GB load and supported vehicle/viewer capacity need the VPS. No production performance budget is claimed. |

### Database scope from the supplied report

| Item | Status | Remaining work / execution boundary |
|---|---|---|
| D1 committed migration chain | Tested | Committed V37–V52 and companion configuration files; full PostGIS migration chain passes CI. |
| D2 migration-backed profile and constraints | Tested | Flyway and ORM validation plus six additional database constraint cases pass CI. |
| D3 partitioning/retention | Open | Monthly telemetry partitions, capture-time BRIN and configurable raw/summary retention remain. |
| D4 migration rehearsal | Open + external | Owner-run export/restore tooling, V39/V47 reconciliation and rehearsal record remain; actual restored data requires owner export/staging. |
| D5 nonblocking index deployment | Open | V45/V46/V48 need verified nonblocking builds or an explicit enforced cutover-window-only plan. |
| D6 audit-role completion | Partial/static | Security audit append-only/role tests pass. AI/SMS/licence/command audit immutability and removal of future default write grants remain. |
| D7 4 GB database tuning | Open | Versioned PostgreSQL memory, autovacuum, connection and slow-query settings plus target validation remain. |
| D8 backups and restore drill | Open + external | Nightly dump, WAL/off-server upload verification, 30 daily/12 monthly retention, drill and failure alerts remain. Scripts can be prepared before server/storage access. |
| D9 gateway database | Partial/static | Separate database/role bootstrap passes disposable CI. Thirty-day position retention and actual gateway deployment proof remain. |
| D10 H2/Jackson correction | Tested | H2 excluded from the runtime artifact; intended Jackson mapper version selected and regression-tested. |

### Server, monitoring and release acceptance

- **Server preparation remains partly open before access:** reviewed provisioning/firewall/SSH/fail2ban scripts; 4 GB limits/non-root service profiles; hosted-AI spend-cap configuration; migration-only health-checked deploy/rollback; nginx/TLS/renewal configuration and runbooks. The web standalone image is built/scanned and starts successfully as a non-root user. Server execution remains external: host, named sudo account/key, chosen SSH port, DNS, fresh secrets and storage/provider details.
- **Observability remains open:** internal ingest/reject/socket/queue-age/command metrics, external checks, backlog/disk/certificate/backup failure delivery and daily silent-device reporting. Existing Actuator support does not establish these operational workflows.
- **Phase 6:** CI with zero skipped database cases is tested. Restored-data staging, installed-model hardware, the complete populated route × role × account × object × licence action matrix, measured 4 GB load and cutover remain. Latest UI state acceptance is a bounded subset of that full matrix.
- **Measured performance:** no approved production p95, 500-vehicle map, ingest-to-screen, session latency, map-usability or supported-capacity result exists. Browser layout/response-order fixtures and CI migration checks are not load evidence.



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
