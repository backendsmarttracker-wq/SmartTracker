# Smart Tracker remediation report

## Performance checkpoint · 17 November 2026 (CI PostgreSQL/PostGIS, production profile)

Measured by `.github/workflows/performance.yml` on a GitHub-hosted runner, not the 4 GB server: least-privilege roles, migration command, 500 simulated trackers (GT06 + Teltonika, 10 s interval), 1.01 M seeded positions, 30 API viewers (k6) and 10 realtime sessions. Runner variance applies; budgets are API p95 < 300 ms and ingest-to-screen < 2 s.

| Measure (p50 / p95) | First run 43851180666 | Latest-state table 43859915330 | Hashable joins 43862249714 (`4cb72f0`) | Bulkhead + caches 44037701558 (`c8d61ea`) |
|---|---|---|---|---|
| API, all requests | 1.8 s / 7.2 s | 0.82 s / 2.41 s | 0.54 s / 2.41 s | 18 ms / 473 ms |
| Session check | 1.9 s / 3.6 s | 0.41 s / 1.25 s | 0.31 s / 1.03 s | 8 ms / 185 ms |
| Live-map page | 1.16 s / 3.45 s | 0.97 s / 1.92 s | 0.54 s / 1.34 s | 138 ms / 641 ms |
| Dashboard snapshot | 5.6 s / 8.5 s | 1.88 s / 3.16 s | 2.04 s / 2.99 s | 8 ms / 280 ms |
| Error rate · requests completed | 0.5 % · 2,373 | 0.02 % · 4,757 | 0 % · 5,201 | 0 % · 12,085 |
| Teltonika commit-to-ACK | — / 8.7 s | — / 8.4 s | 2.4 s / 9.0 s | 17 ms / 487 ms |
| Ingest-to-screen | 103 s / — | 25 s / — | 21 s / 29 s | 0.59 s / 2.3 s |

Fixes were chosen from pg_stat_statements and auto_explain plans only: a scalar latest-row subquery hashed the whole telemetry table (replaced by V61 `device_latest_state`); an OR join on licence slots produced a 500 × 500 comparison (now a UNION ALL slot-owner join); the fuel-source NOT EXISTS ran as a per-vehicle anti-join (now a hashable NOT IN). Production acceptance passed on every commit, including PostGIS cases V53–V61; local suite 645 tests, 0 failures, 13 PostgreSQL-only skips.

**Fourth run (`c8d61ea`):** API requests are limited to the pool minus four reserved connections; realtime delivery reuses each viewer's decision for at most 5 s (connect/subscribe fresh, capture-time boundary per message); dashboard snapshots are reused for at most 10 s per resolved scope and permission set; the licence-ancestry exclusion is built once as a hashable set. Result: 0 rejected ingestion tasks (from ~56,000), 0 ACK timeouts and 0 disconnects (from 3,501 and 25), all 500 trackers connected, 0 % errors and 2.3× the completed requests. An uncached dashboard snapshot now costs about 160 ms of database time (four queries of 37–46 ms, previously ~410 ms each); the 8 ms median is mostly cache hits, and CI uses one viewer account, so production hit rates will be lower.

**Still not met:** API p95 473 ms (budget 300 ms; the live-map page p95 641 ms is the largest contributor, from per-device latest-report and latest-position history lookups) and ingest-to-screen p95 2.3 s (budget 2 s; median 0.59 s). These figures are from the CI runner; the 4 GB server measurement remains open.

## Integration checkpoint · 16 November 2026 (independent takeover)

Independent verification and remediation of the published revision. Work is committed to the authorised repository only; no pull request, deployment or production access.

| Area | Result | Evidence and limits |
|---|---|---|
| Prior CI claim | Confirmed | Run 43822005876 (`1688ab7`): all seven jobs green; 534 backend tests, 0 skips. |
| Browser fixes from the previous checkpoint | Reproduced | 57/57 checks, 48 views, both themes, 0 console/page errors on the integrated build; new archive, connectivity and password-refusal flows 4/4. Correct-password engine control requires Redis and is exercised by the performance workflow. |
| Ingestion (S1–S4) | Implemented and tested locally | Commit-before-acknowledge MQTT, per-record packet quarantine, event-time latest state, GPS validity, dedicated bounded alert-job queue (V53, V54). |
| Commands and activation (S5, S6, S9) | Implemented and tested locally | Mandatory idempotency keys, locked dispatch re-verification, stale-attempt recovery, pre-I/O SMS audit, current-SIM activation replies, transfer clean-up (V55). |
| Licensing and archive (S7, S8, S10) | Implemented and tested locally | Trial operational rule, timestamptz/UTC, bounded deadlock-free renewal, archive instead of delete (V57, V58). |
| Web (S12, P3) | Implemented; browser subset tested | Shared dialogs, capability gating, connectivity toggle, password-confirmed controls, server paging, server geocoding (V59). |
| Operations (D3, D5–D9, S11, server) | Implemented; CI validation pending | Migration command, deploy/ stack, nginx/TLS, hardening, firewall guard, backups, monitoring, runbooks, CI deploy-config job, BRIN/retention (V60), DELETE allow-list. |
| Performance | Tooling ready; measurement pending | CI performance workflow on PostGIS with the production profile; embedded-database preview figures are not valid performance evidence (no migration indexes). |

Integrated local backend: **639 tests, 0 failures, 0 errors, 13 PostgreSQL-only skips**. Web: lint clean, TypeScript clean, 25/25 unit tests, build 157/157. Remaining: scoped realtime fan-out (P1), latest-state table (P2), remaining keysets/N+1/caches, measured PostgreSQL and 4 GB capacity, restored-data staging, hardware and provider acceptance, full populated role/action matrix, and server rollout. See REMEDIATION-PLAN.md.

## Browser acceptance and prompt status · 16 November 2026

**Tested:** 57 browser checks passed: 48 views at 1440/1366/1024/768/390/360 px in both themes, plus nine functional/error checks. Final runs have zero application console errors and zero page exceptions. AI suggestion and replay-control contrast meets 4.5:1 in each theme; panel/control bounds and page width checks pass.

Changes found and verified through browser acceptance:

- The top-bar AI button now controls open state directly, avoiding a first-click event-listener race. Suggestions use theme surfaces and readable metadata type.
- Replay controls use shared theme tokens, visible icons and a clear primary Play/Pause button instead of legacy colour classes that produced white-on-white controls.
- Leaflet stops tracked animations during teardown and disables the CSS zoom completion path that could run after route removal. Six repeated replay-to-map transitions pass without exceptions.
- Tenant administrators can read the scoped dashboard insight list. A regression checks own access, foreign-account denial, platform-health denial and viewer denial. Existing detail/action role restrictions remain unchanged and part of the broader role review.
- Viewer dashboards omit manager-only insight requests/cards. Browser checks verify the request is absent rather than suppressing a forbidden response.
- Scope/account-role chat isolation, pending-action clearing, cancelled stale replies, empty-scope disabling, camera/tab stale-response isolation, preserved History dates, client navigation, autoplay and return-to-map selection pass.

**Other tested evidence:** strict normal npm lint has zero warnings; production standalone build including type checking passes; 22 web unit tests pass. Backend embedded regression has 534 cases: 526 executed successfully, eight database cases deliberately skipped locally. The latest focused HTTP/account integration suite passes 16 cases. Earlier published revision 3cb8478 passed CI with 533 cases and zero skips, including PostgreSQL/PostGIS; the added regression increases the suite to 534. New source must pass CI before its images count as verified.

**Fixtures and limits:** account/login/licence/directory/dashboard wiring uses the actual isolated backend. AI streams, route points, offline camera events and delayed tab responses are explicit browser fixtures; provider tiles are deterministic images. Real AI, map delivery, media, SMS/hardware, database load and 4 GB capacity are unverified. These 57 checks are a subset of the full populated role/action/licence matrix.

**Static-only review:** the complete production prompt is itemised at the top of REMEDIATION-PLAN.md. Several reliability, performance, retention, audit-role, backup, monitoring and deployment-tooling requirements remain implementable before VPS access. Server execution, restored-data/hardware/provider acceptance and capacity measurements require further owner inputs. Production readiness is not claimed.

Machine-readable evidence, check names and normalized source hashes: ../web/docs/verification/ui-state-acceptance-2026-11-16.json. The 48 screenshots are retained in the local verification workspace. Implementation Prompt and Start Here are synchronized. No PR or production connection/deployment was made.


## Publication checkpoint · 16 November 2026

- Publishing destination: backendsmarttracker-wq/SmartTracker, with backend/ and web/ components and a fresh repository history. Local source checkouts remain intact. No pull request or production deployment is part of this checkpoint.
- Backend: corrected the Boot Jackson 2 BOM property, verified the HTTP converter uses the pinned mapper, and made H2 test-only. Embedded regression: 525 passed, zero failures/errors; 8 PostgreSQL/PostGIS cases skipped locally by owner choice. Added migration-backed ORM validation and V33/V37/V39/V40/V52 constraint tests; the CI evidence gate requires all database checks to execute without skips. Remote database acceptance is not yet established.
- Web: removed legacy lint-warning exceptions; full-source strict lint, TypeScript, 22 unit tests and production standalone build pass. Added an unprivileged standalone Docker runtime. AI history is keyed by account/permissions/scope; camera events and map tabs are keyed by selection; remote-tab requests abort on change and avoid overlapping polls; History links initialise and update through client navigation. Latest state changes still require browser acceptance.
- Documentation: updated the route/behaviour contract and synced Start Here. Source scan reports no excluded system names or previous publishing identity; a fully redacted Gitleaks scan reports no leaks in the publishing copy.
- This is an initial source/CI publication checkpoint, not completed production remediation. The expanded production scope still includes ingestion quarantine and ordering, durable command/activation refinements, licence edge cases, archive/privacy checks, performance/data-layer work, real-provider/hardware acceptance, restored staging and measured 4 GB capacity. New-server host and named sudo access have not been provided; no current production access is permitted.


## Pipeline, lifecycle and acceptance checkpoint · 15 November 2026

This checkpoint supersedes earlier status and counts below. Work is local: no PR, push, production connection or deployment. The owner explicitly chose to defer PostgreSQL/PostGIS verification to CI or the new server. No local database server was initialized or started; application tests use disposable embedded fixtures.

| Area | Delivered | Evidence and remaining limits |
|---|---|---|
| Licence lifecycle | Plans has account-specific grace and automatic-renewal controls. Defaults are zero grace and automatic renewal off. Only root may change grace (0–30 days); scoped administrators may opt in to renewal (0–60 lead days). Renewals consume a full, existing, same-plan seat from the same account, carry remaining paid time, recheck the approving actor's current permissions/token version and active ancestry, and never mint stock. Lead time is capped at half a short term. Trial accounts need ordinary finite issued seats and retain account/ancestor device caps. | SQL and real HTTP/worker tests cover root/tenant/viewer boundaries, foreign accounts, no stock, revoked approval, expiry, concurrent renewal and Trial accounts. Grace uses exact UTC instants plus whole 24-hour days; no implicit parent-policy inheritance or cross-account debit. Browser save/reload and twelve width/theme views passed. PostgreSQL plans/concurrency still need CI. |
| Durable alert email | V50 records opted-in email intent in the alert transaction. Short worker leases recover after restart; attempts/backoff and delivery age are bounded. Delivery rechecks recipient address, settings, device scope, capture time and current entitlement. Signed, receipt-protected callbacks retain early events and prevent negative outcomes regressing to delivered. Unsupported alert keys/filter combinations do not imply email consent. | Eight isolated queue tests plus a real alert-to-outbox/disabled-recipient test passed. Stored acceptance and provider delivery state are distinct. Real provider delivery, configuration and operational monitoring remain unverified. Retrying is kept inside the provider's documented idempotency window: [provider specification](https://resend.com/changelog/idempotency-keys). |
| Engine commands | V51 records a submission claim before provider I/O. The frontend/proxy preserve Idempotency-Key across authentication retries. Actor, device and action bind each key; concurrent duplicate claims submit once. Safety-sensitive SMS uses one attempt. An ambiguous result is retained as unconfirmed and is never replayed automatically. Motion/ignition/GPS and current account/licence checks remain. | Concurrency, key misuse, ambiguous-state, single-send and motion-safety fixture tests passed. A provider delivery receipt never proves the device applied a command. Legacy clients without a key cannot obtain duplicate-request protection across separate calls. Hardware acceptance remains required. |
| Activation | Registration/check intent is persisted before after-commit dispatch. Timeout recovery reads at most 100 devices. The async worker checks that ownership/SIM still match and uses a targeted pending-state update, avoiding detached ownership merges or overwriting a newer healthy reply. Reply handling locks the device; device updates write only changed fields. SMS health replies no longer create a synthetic fresh GPS sample without a reliable capture timestamp. | Focused activation checks and the full suite passed. Real SMS timing, model configuration, multi-instance activation scheduling and physical-device commissioning remain unverified; this is not a per-step exactly-once hardware protocol. |
| Account and action acceptance | All seven base roles have real HTTP checks for directory scope, write authority, privileged APIs and foreign/unlicensed controls. 219 protected API method/path combinations reject anonymous requests. Endpoint inventory is regenerated from controllers. Existing descendant, profile, licence, revocation and realtime tests remain. | This does not prove every populated table action for every role. The earlier 85-route/340-view desktop/phone/theme audit remains applicable to the frame; current lifecycle/Map/hub checks passed separately. Full populated route × role × object × feature acceptance, real socket/load and cross-node publication remain open. |
| Privacy and Dashboard | V49 capture-time ownership boundaries retain raw history while excluding previous-owner telemetry, legacy locations, fuel, video, alerts, trips and SMS reports. Cache and queued socket delivery recheck capture time. Operational Dashboard data requires current entitlements; multi-tank totals do not hide missing readings. | SQL/ORM, rollback, retention, transfer, missing-tank and revocation tests passed. Historical ownership archive UI, complete legacy-path audit and PostgreSQL plans remain open. |
| UI and dependencies | Marketing keeps its logo; login form has no logo, wordmark, extra heading or visible photo credit. One pill switches themes and both sidebar colours follow dark mode. Plans retains its tabs and adds scoped lifecycle settings and a Grace-until column. Boot 4.0.9 runtime graph remains at 181 dependencies with zero reported findings in the last OSV scan. | Frontend production build and changed-file lint passed. Login/theme checks and responsive lifecycle screenshots passed. Jackson 2 compatibility remains technical debt; the advisory result is point-in-time evidence. |

Latest complete local backend regression: **526 tests, zero failures/errors, 2 PostgreSQL/PostGIS checks skipped by explicit owner choice**. Subsequent focused HTTP reapproval and SMS correlation-before-dispatch tests also passed. Expired renewal approval is visible and can be renewed without changing settings; removing an approving user pauses renewal while preserving grace. The actual deletion constraints remain a PostgreSQL/CI verification gate. No real notifications or engine commands were sent. Migrations now extend through **V52**. CI is configured to run both database checks and fail if either is missing, failed or skipped; that CI job has not been run from this local-only delivery.

Remaining acceptance: complete populated role/action coverage; actual provider callbacks/delivery and hardware/media commissioning; transport/load, cross-node behavior and operational monitoring; PostgreSQL/PostGIS migrations/privileges/query plans in CI/new-server; owner token rotation and approved new-server rollout. Do not describe these local results as production certification.

## Report, AI and vehicle-capacity checkpoint · 14 November 2026

This checkpoint supersedes older pending descriptions for these specific paths. Work is local; no PR, push, production connection or deployment occurred.

| Area | Changed | Verification and remaining limits |
|---|---|---|
| Reports | Fuel sensors, video cameras and SMS identities use canonical descendant scope and current device entitlements, including root fleets. Fuel-only permissions are enforced for fuel reports. Foreign gateway/driver links cannot enrich results. Video analytics use database aggregation. | Real H2 HTTP tests cover child-account reports, multi-tank readings and immediate disappearance after licence revocation. Synchronous source is limited to 1000 registry devices; fuel trips to 1000; raw event/SMS rows to 10000. Oversized requests fail explicitly instead of returning partial totals. Queued large exports and PostgreSQL plans remain open. |
| AI tools and results | Fleet tools use the licensed vehicle scope, batched latest status, actual multi-tank sensor readings and shared Maintenance queries. Cache identity changes with plan permissions. Insight list/detail/ack recheck scope and feature eligibility before returning cached content. | Unit and HTTP tests cover scoped reads, missing tanks, feature downgrade and acknowledgement boundaries. Legacy background insight generation still needs bounded scheduling, producer-scope and lifecycle reconciliation; this is not full AI pipeline acceptance. |
| Vehicle capacity | Registration, bulk import, transfers, accessory detachment/type changes and quarantine approval check configured account and ancestor limits under shared tree locks. Fuel sensors and attached cameras do not consume vehicle slots. Foreign or disabled user assignments fail. | Tests cover ancestor limits, batch rejection, concurrent final-slot claims, transfers and registration APIs. Existing overage may remain, but growth is blocked. Browser fixtures explicitly configure enough capacity. Vehicle-to-accessory conversion is rejected while attached children remain. Full PostgreSQL concurrency remains unverified. |

Latest complete backend regression: **451 tests, zero failures/errors, two external database checks skipped**. The skipped checks require disposable PostgreSQL/PostGIS; H2 is not a substitute. All 22 web unit tests passed again; the frontend runtime did not change in this checkpoint, so the prior production build remains applicable. Fresh isolated browser checks passed Dashboard totals, licence issue/retry/assign/renew, cursor Fleet loading, three hub overviews and Maintenance create/edit/detail/delete, server filters and account selection beyond the first 20 results. Maintenance dialogs passed 1440/1366/1024/768/390/360px in light/dark with no overflow or uncaught JavaScript errors. Provider map requests were blocked; every route, console/network message and live transport was not covered.

Release gates remain: two unresolved Spring MVC dependency findings, owner map-token rotation, PostgreSQL/PostGIS migrations and plans, complete route/role/licence acceptance, background jobs and durable ingestion/delivery, provider/hardware integration and new-server rollout. Trials/grace/automatic renewal are not implemented. No production-ready claim is made.

Realtime follow-up: outbound STOMP telemetry, location, fuel and alerts use the canonical current account tree and device licence on every delivery, including root fleets. Fuel alerts require fuel permission and entitlement. Per-device destinations must match payload device IDs. Driver-score events validate the account, driver, trip and video entitlement. Verified socket actors are resolved from the database without relying on an HTTP security context; legacy signed mobile API tokens remain supported. Ten channel tests, four delivery-service tests and a database-backed asynchronous issue/assign/revoke test passed. Latest full suite: 451 tests, zero failures/errors, two external database checks skipped. Real WebSocket transport under load, fan-out cost, cross-node invalidation, durable publication, provider/hardware acceptance and the remaining endpoint families remain unverified.

Final AI action follow-up: seven focused action/permission tests passed after correcting cancellation feedback. Cancelling a completed proposal preserves COMPLETED and reports that it already executed; it cannot undo the work order. Confirm/Cancel controls disable while a request is pending. The final frontend production build passed. Maintenance/tenant-picker targeted lint has zero errors/warnings; AI-panel lint retains one pre-existing reset-effect warning. These AI button states were build-checked, not exercised in the Maintenance browser flow.

## Integration checkpoint · 14 November 2026

This checkpoint supersedes older pending-UI and per-sensor-fetch descriptions below. No new PRs, pushes or production deployment.

- Accounts: shared scoped account/user tables, Overview/Devices/Users detail tabs, parent/subaccount forms, explicit platform-user creation and capability editor. Settings exposes Accounts and Licences. Nested account forwarding, form labels and the platform-grant request envelope were corrected during browser testing.
- Licences: root-only issuance; capability-driven delegation, assignment and renewal; shared tenant inventory/consumption/catalogue with bounded account choices. The three AI plans remain unchanged.
- History and Fuel: cancellation and keyed private state; bounded replay and history; Fuel now uses a paged batch sensor API instead of per-sensor HTTP requests. Missing, unlicensed and stale states are explicit.
- Live map: scoped server-search/cursor paging, 100 registry rows per page, explicit page counts, Previous/Next and independently resolved vehicle links. Location, fuel and video use separate licence gates. Legacy unselected recent feeds are bounded to the first 200 registry candidates; full-feed and realtime entitlement work remains.
- Cards: SQL aggregate totals with at most six recent/attention items; no duplicate final destination KPI. Feed titles wrap at 14px with separate 12.5px status lines. Camera registration is not presented as a streaming count.

Latest full backend suite: **451 tests, zero failures/errors, two external database checks skipped**. All **22 web unit tests pass**. Final production build and focused form/overview lint passed. After the device-write ancestry guard, 19 focused backend checks passed. Browser account creation, tenant delegation, suspension and platform grants passed. Loaded map panels and all three hub overviews passed at 1366/390px in light/dark without page overflow or uncaught JavaScript errors. Map lint retains five legacy warnings. Older six-width/two-theme fixture results remain historical; they are not a new claim that every modified route has passed. PostgreSQL migrations/plans, full hubs/permissions, provider rendering, hardware and production remain unverified. Backend still has two Spring MVC package findings; owner map-token rotation remains pending.

Maintenance follow-up: Latest Maintenance follow-up: the full backend suite ran 451 tests with zero failures/errors and two external database checks skipped. All 22 web tests and the production frontend build passed. Targeted changed-file lint passed without errors or warnings. Browser work-order create/edit/detail/delete, server status/search, selection beyond the first 20 accounts, and dialogs at 1440/1366/1024/768/390/360px passed in light/dark with no page overflow or uncaught JavaScript errors. Provider map traffic was blocked. PostgreSQL plans/migrations, hardware/provider operation, all remaining hubs/gates and production rollout remain unverified.

Implemented behavior: Work orders now use server-paged shared tables, standard Add/Edit and deletion dialogs, status/search, canonical account/device checks and transactional audits. Tenant selection and account form choices use bounded server search. AI-created work shares these guards; stale proposals return EXPIRED and confirmations lock against duplicate execution. Maintenance reports include authorised children and reject more than 10000 synchronous rows. The stale report-result cache was removed; other report/AI/realtime migrations remain open.

Updated 13 November 2026. Work is in progress. No server was accessed, migrated or deployed. A listed future check is not a passing result.

Delivery update: at the user's request, further work stays local and no additional pull requests are raised. Existing PRs are unchanged.

| Area | Status | Evidence / next check |
|---|---|---|
| Baseline | Closed locally | Incoming mobile realtime compatibility reviewed; repositories reconciled before remediation branches. |
| Backend startup/owner work | Fixed in code · rollout pending | [Backend PR #2](https://github.com/Richdadbtc/tracpro-backend/pull/2); selected unit/CLI and disposable PostGIS CI passed. |
| Web sessions/CSRF/headers | Fixed in code · rollout pending | Canonical src/proxy.ts, nonce CSP, exact same-origin writes, host-only cookies, no browser credential persistence, verified admin guard and refresh-token logout forwarding. See docs/WEB_SECURITY.md. |
| Web verification | Verified locally | Production build/TypeScript and targeted lint passed; local production-mode browser check confirmed CSP hydration, nonce renewal, storage cleanup, CSRF, cookie flags, forged admin rejection and two logout revocations. |
| Remaining Phase 1 | Next review themes | See REMEDIATION-PLAN.md; not claimed closed. |
| Patched web dependencies | Verified locally; not published | Next.js/ESLint 16.4.6 pinned; compatible transitive updates. Production npm audit: zero vulnerabilities. Full dev audit: seven moderate findings remain. 17 Node tests, TypeScript and production build pass. Lint: zero errors, 36 visible warnings including scoped legacy fetch-effect diagnostics. See docs/DEPENDENCY_SECURITY.md. |
| Public configuration audit | Fixed locally | Reviewed three used public variables plus one deprecated local label; build/start rejects unreviewed names, private tokens, embedded credentials and insecure remote origins. docs/PUBLIC_ENVIRONMENT.md. Historical token rotation remains an owner action. |
| Account and licence hierarchy | Local kernel and gateway implemented; full rollout pending | Account-tree/capability resolver, protected default account, root grant API and conserved licence slots are implemented locally. Inventory, consumption and three-plan catalogue use real APIs. Full delegated-admin UI, child-account creation and all feature gates remain incomplete. |
| Phase 2 | Not started | Ordered after Phase 1 local/code acceptance. |
| Phase 3 | Not started | New-server templates and disposable tests only; server/hardware checks remain external. |

## Owner actions

Latest local functional checks: 386 backend tests, zero failures/errors, two external database checks skipped; 22 web tests pass. Latest production build passed. Isolated browser checks passed for Dashboard totals, licence create/assign/renew and idempotent issuance retry, scoped cursor continuation and History/expense picker keyboard/viewport behaviour at 1440/1366/1024/768/390/360px in both themes. Expense saving passed. Fuel Monitoring loaded a fixture sensor at 1366/390px in both themes without page overflow. No uncaught JavaScript errors occurred. External map requests were blocked during the fixture, so provider rendering and every console/network message are not covered by this result. Targeted lint: zero errors, one existing fetch-effect warning. Tests use disposable local data and do not establish production or physical-device operation.

UI refinements are part of every hub's acceptance: consistent small selects, searchable bounded directories, viewport-safe dropdowns, content-sized dialogs, visible actions, labels/focus, balanced cards, mobile layout and both themes. History's duplicate search was removed. Operations and ledger forms no longer eagerly download every device to populate choices; successful mutations invalidate the scoped read cache.

Fuel Monitoring's oversized directory request was replaced with scoped cursor traversal. Reading requests have at most four concurrent workers; polling pauses while hidden, scope changes cancel requests and device history responses are guarded. Shared theme tokens and larger labels replace legacy neutral colours and tiny metadata. Batch reading queries, fuel-only account permissions and live sensor operation remain unverified; this is not a measured large-fleet performance claim.

| Action | State |
|---|---|
| Rotate previously published map token; apply domain restrictions | Owner action pending; do not rewrite public history. |
| Generate fresh JWT, DB, Redis, gateway and webhook/provider secrets on the new server | Pending secure provisioning; never copy old host credentials. |
| Grant a named non-root SSH deployment user with approved key on the new VPS | Pending; no current production access requested. |
| Enable provider backups/snapshots and independent backup storage | To confirm on new server. |
| Supply installed device models/firmware and IP/domain addressing | To confirm with physical devices. |
| Agree cutover and acceptance window | Pending; no release executed. |

Current production commands, when required, are written for the owner to run and review; they are never executed by this remediation session. Final report statuses distinguish fixed in code · rollout pending, to confirm on server, to confirm with hardware and next phase.

## Summary-card and filter recovery · 21 November 2026

Recovered and completed the interrupted Vehicles/Devices/SIM summary work. Labels stay visible
while loading; successful zero and unavailable counts are distinct, and failures offer retry.
PostgreSQL summary grouping uses projected status aliases; SIM inventory exposes scoped totals.
Vehicles/Devices/SIM filters use a compact toolbar panel with draft Apply/Cancel and preserved
table search/preferences. Shared page heroes identify their hub and group; operational overview
cards use real metrics. KPI grids adapt to available content width and phone layouts.

Tenant selection has no visible heading or Previous/Next controls. The account list scrolls
inside the viewport-clamped menu and automatically loads bounded pages; search and Clear/Apply
remain visible. All tenants remains distinct from an empty or explicit selection.

Local verification: 29 web unit tests, five focused backend integration tests, strict lint and
production build pass. Six browser check groups passed: visible/zero counts; 45-account scrolling,
search and selection; filter drafts/search retention/Escape; count-error retry; six widths in both
themes; and three operational hub overviews. No uncaught application errors occurred. Browser APIs
used controlled fixtures; the plain-HTTP standalone preview logged HTTPS-upgrade resource errors,
so this is not a zero-network-error claim. Production HTTPS and the new PostgreSQL grouping
regression require release/CI verification. Design-reference documentation and Start Here are in sync.

The owner subsequently authorised deployment through the repository's existing acceptance and
production workflows. This supersedes the earlier no-release statement for this UI correction only;
provider/hardware operation and complete populated role/action acceptance are not established here.

### Primary metric colour depth · 21 November 2026

Primary summary cards and report totals now use saturated semantic fills with white
labels/values/icons, matching the dashboard motion row. Deep fills remain constant
across themes; hover darkens slightly and loading retains its colour. Lower dashboard
bands and chart/content cards use plain theme surfaces. Scope covers the shared fleet,
hub, place, fuel, alert and administration metric classes; content/table surfaces stay neutral.
The reference source and Start Here documentation are synchronized.

Pre-release browser validation used the edited CSS over deployed assets with isolated
API/realtime fixtures. Seven check groups passed, including six widths in both themes,
all seven palette fills and neutral dashboard surface rules. White-copy contrast at
the brightest point of the sheen ranges from 4.62:1 to 6.29:1; hover and loading pulse
retain at least 4.53:1. No unexpected console or
application errors occurred (one intentional summary failure exercises Retry). This
visual check does not establish provider, hardware or customer-data workflow acceptance.

Selection refinement: shared summary, alert and vehicle-state cards no longer add a
persistent outline, ring or inset shadow when selected. Filter actions and pressed
semantics remain; an outline appears only for keyboard focus.
