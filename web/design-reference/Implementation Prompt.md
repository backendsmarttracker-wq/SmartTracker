# Smart Tracker — design implementation handoff

## Device archive, licence time and renewal checkpoint · 16 November 2026

| Area | Delivered | Evidence and remaining limits |
|---|---|---|
| Device removal | Removing a device (user `DELETE /api/v1/devices/{id}`, admin `DELETE /api/v1/admin/devices/{id}` still 204) now archives it instead of deleting it. Deletion would cascade through telemetry, alerts, fuel, trips and scores. V58 records `archived_at`/`archived_by`, releases the licence seat, removes the device from the directory, live map, dashboard/hub counts and vehicle capacity, stops IMEI resolution and makes IMEI, BLE MAC and fuel-slot identifiers unique among live devices only. A vehicle with attached accessories must have them archived or detached first. The admin console button and confirmation say **Archive** and explain that history is kept. | H2 HTTP tests cover archive, history survival, 404 afterwards, IMEI re-registration and the accessory rule; a PostgreSQL CI case covers the partial unique index. There is no restore action: re-registering the IMEI creates a new live device. Archived history is preserved and visible to trusted reporting (`reporting.devices.archived_at`); an in-app archived-history report remains open. |
| Licence time | Licence timestamps are timestamptz (V57, existing values read as UTC). JVM, Hibernate JDBC and container zone are pinned to UTC; grace adds exact 24-hour periods. | Exact-expiry, grace-boundary and Europe/London fallback-hour tests pass; PostgreSQL column/session-zone case runs in CI. |
| Trial and renewal | Trial accounts operate like Active ones for vehicle writes and capacity while still needing finite seats and limits. Automatic renewal skips seats lapsed beyond grace + 1 day, commits attempt markers independently with a 15-minute backoff, and locks licence packs in id order. Root can move tenant stock only within that tenant's branch. Administrators cannot change their own account's status. | Unit, concurrency and HTTP-level regression tests pass. |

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

Latest complete backend regression: **451 tests, zero failures/errors, two external database checks skipped**. The skipped checks require disposable PostgreSQL/PostGIS; H2 is not a substitute. The frontend runtime did not change in this checkpoint; its prior 22 passing unit tests and production build remain the applicable evidence.

Release gates remain: two unresolved Spring MVC dependency findings, owner map-token rotation, PostgreSQL/PostGIS migrations and plans, complete route/role/licence acceptance, background jobs and durable ingestion/delivery, provider/hardware integration and new-server rollout. Trials/grace/automatic renewal are not implemented. No production-ready claim is made.

## Runtime delivery update · 14 November 2026

Functional frontend/backend wiring across the included hubs is now authorised, starting with Dashboard. This supersedes older styling-only instructions below. Track incomplete work in the repositories' remediation plans and reports. No new PRs or production connections. Backups and payment gateway remain excluded.

- Dashboard uses `/api/v1/dashboard/snapshot` for database totals, with optional AI loading independently. Mileage uses `/api/v1/dashboard/mileage` with server search and bounded pages; more rows load inside its short card, without page expansion. CSV export explicitly covers loaded rows.
- Device directories support a scope-bound cursor endpoint in addition to numbered table pages. Every cursor page rechecks access. Invalid account selections fail; empty selection never becomes All tenants.
- A protected default fleet account, **SmartTracker**, receives genuinely unassigned vehicles and vehicles returned from tenant assignments. Preserve customer ownership and vehicle identity. This account is separate from root privileges and consumes normal device licences.
- Licence tabs are **Inventory** (`/admin/billing`, route retained), **Device consumption** (`/admin/licences/consumption`) and **Plans** (`/admin/licences/catalogue`). Catalogue: **Basic + AI**, **Video + AI**, **Advanced + AI** only. No standalone Basic, additional Fuel plan, pricing table or payment flow. Create packs, delegate seats, assign, release, renew and revoke through `/api/v1/licences`; the UI must use server responses, not optimistic mock inventory.
- Licence slots conserve quantity and remaining time. A transfer releases the previous account's seat. A revoked or expired slot cannot silently grant access. Root operational fleets have no entitlement bypass. New passwords use a 15-character minimum and the current hashing byte limit; no operator credentials belong in any handoff artifact.
- Performance acceptance includes bounded queries/payloads, appropriate cursor paging, short-lived memory caches partitioned by actor/permissions/scope/query, mutation/sign-out invalidation, request deduplication, cancellation, and visibility-aware polling. Do not cache authority or persist private rows in browser storage. Measure actual results.
- Verify light and dark surfaces, the neutral sidebar in dark mode, phone drawers/bottom sheets, scrollable tabs/tables, accessible form labels and focus, plus loading/empty/error/retry states at all required widths.
- Refine UI as each hub is wired: use consistent 36px controls, native selects for small option sets and bounded searchable comboboxes for large directories; dropdowns stay within the viewport. Dialog widths follow content (compact confirmation, standard form, wide media/detail), with one header/body/footer pattern, scrollable bodies, visible actions, focus trapping/restoration and Escape behaviour. Correct cramped heroes, inconsistent tabs, misleading card copy and overlapping figures when encountered.
- Runtime History, operations forms and maintenance ledgers use a shared keyboard-accessible device combobox. Search returns 20 scoped identities at a time with cursor continuation; after 200 displayed choices ask for a narrower search. Popups open above or below their field within the viewport, including inside dialogs. Resolve an existing selection separately without downloading the fleet. History starts without an arbitrary first vehicle; incoming vehicle links remain supported. Remove the duplicate advanced vehicle search. History cards, segments and replay controls use the active theme's surface/text tokens.
- Account management uses scoped `/api/v1/accounts` APIs. Root account routes remain available; Settings › Accounts supports authorised parent/child creation, limits, status and empty-account deletion. Detail tabs are Overview, Devices and Users. Root user management creates explicit platform administrators; their capabilities and account trees are edited separately. Suspending an ancestor revokes descendant sessions; reactivation cannot revive old tokens. The default account identity is protected; its plan metadata and vehicle limit remain editable.
- Settings › Licences exposes Inventory, Device consumption and Plans to authorised account administrators. The protected root alone issues inventory. Delegation and assignment use server-resolved account capabilities; no tenant or platform administrator can mint stock. Inactive ancestry blocks new issuance, delegation and assignment as well as operational entitlement.
- Live Fleet uses `/api/v1/live-tracking/objects/page`: 100 registry records per cursor page (server maximum 200), Previous/Next, server search and explicit tenant IDs. Counts describe the current page; unlicensed registry rows are omitted without discarding cursor continuation. A selected vehicle link resolves independently within the selected scope. Fuel and camera enrichment require their respective plan modules. Account/scope changes unmount private state and cancel the current request. The legacy recent notifications/history summaries are bounded to the first 200 eligible registry candidates when no vehicle is named; a complete fleet-wide feed remains follow-up work.
- Control Center, Video and Maintenance overviews use `/api/v1/workspaces/{module}/overview` database totals with at most six recent and six attention items. Registered cameras are not labelled as streaming. Maintenance overdue dates use UTC. Do not restore the redundant final destination KPI card. Work orders and their report links use the shared scoped Maintenance API.
- Fuel Monitoring uses `/api/v1/fuel/sensors` with numbered pages, one batch licence check and a batch latest-reading query. It no longer sends one HTTP request per sensor. Unlicensed, missing and stale readings are explicit; totals are database counts. Polling pauses when hidden and requests cancel on scope change. History requests are bounded to 24 readings in the chosen 24-hour window. V43 PostgreSQL index execution, fuel-only role coverage and live hardware readings remain unverified.

Latest Maintenance follow-up: the full backend suite ran 451 tests with zero failures/errors and two external database checks skipped. All 22 web tests and the production frontend build passed. Maintenance/tenant-picker targeted lint passed without errors or warnings; AI-panel lint retains one pre-existing reset-effect warning. Seven focused AI action/permission checks passed after the final cancellation-feedback fix. Browser work-order create/edit/detail/delete, server status/search, selection beyond the first 20 accounts, and dialogs at 1440/1366/1024/768/390/360px passed in light/dark with no page overflow or uncaught JavaScript errors. Provider map traffic was blocked. PostgreSQL plans/migrations, hardware/provider operation, all remaining hubs/gates and production rollout remain unverified.


- Runtime Work orders (`/app/maintenance`) and Service history use the shared table with server-side paging/search/sort and explicit account selections. Work-order status is a server filter. Add/Edit forms use bounded account/device choices, two-decimal costs and viewport-safe native dialogs. Deletion uses a native confirmation; header More menus close after an action. Form state is discarded on account/scope changes.
- Work-order writes use the canonical account tree, active ancestry, row locks, same-account device validation and transactional audit entries. Unlinked records name an allowed account; root defaults to SmartTracker. Creating or editing linked work requires a maintenance-enabled device licence. Historical records stay readable in their original account after expiry or transfer; their saved identity is not replaced with another tenant’s current device data. Completed/reopened timestamps are maintained.
- Tenant scope searches 20 accounts per page on demand, retains draft selections across result pages, and resolves a selected label separately. All tenants/All managed accounts is distinct from checked accounts. The shell loads only 20 initial account labels; account form choices use server search rather than an eagerly downloaded directory.
- AI maintenance confirmations execute through the same work-order service and lock their proposal row. Confirm/Cancel controls disable while a request is pending; cancelling completed work preserves COMPLETED and reports that it already ran. Expired confirmation returns an EXPIRED response with no execution; duplicate confirmation cannot create another ticket. Tenant administrators use the same functional role boundaries as legacy tenant admins. Client-facing AI reads now use current scope/feature gates; background insight production remains follow-up work.
- Maintenance history/due reports use the shared account-scoped SQL path, including authorised descendants. Synchronous results are bounded to 10000 rows; exceeding that limit returns an error rather than a partial report. Existing Africa/Lagos report-date semantics remain. Reports validate explicit account IDs before generating data. The old 30-second derived-result cache and its unbounded fleet-hash query were removed. Video/Fuel/SMS report reads now use canonical scope and current licences; large queued exports, remaining realtime feeds and background AI production remain incomplete.

- Realtime follow-up: outbound STOMP telemetry, location, fuel and alerts use the canonical current account tree and device licence on every delivery, including root fleets. Fuel alerts require fuel permission and entitlement. Per-device destinations must match payload device IDs. Driver-score events validate the account, driver, trip and video entitlement. Verified socket actors are resolved from the database without relying on an HTTP security context; legacy signed mobile API tokens remain supported. Ten channel tests, four delivery-service tests and a database-backed asynchronous issue/assign/revoke test passed. Latest full suite: 451 tests, zero failures/errors, two external database checks skipped. Real WebSocket transport under load, fan-out cost, cross-node invalidation, durable publication, provider/hardware acceptance and the remaining endpoint families remain unverified.

## Required account and licence architecture · 13 November 2026

Implement protected root superadmin → delegated platform administrators → tenant accounts → tenant subaccounts. Subaccounts are child organisations with their own users/assets, separate from additional user logins. The root remains highest and exclusively controls protected platform settings, support contacts, platform-admin authority and licence catalogue/inventory issuance. Platform admins receive explicit delegated capabilities; tenant/subaccount administrators remain within their authorised descendant tree. Missing account/parent values never grant platform privileges.

Tenant selection distinguishes Own fleet, an allowed child, All managed accounts and authorised platform All tenants. Reads intersect server-resolved scope; writes name one allowed account. Invalid selections fail instead of broadening access. Roles, modules, licence entitlements and device assignments remain separate intersecting checks across normal pages, AI, reports and live data.

Licensing requires a typed catalogue, inventory packs, conserved quantities, descendant delegation/splitting, per-device slots, audited release/reclaim, remaining-time preservation, renewal, trials, expiry/grace and feature gates. Root-owned operational fleets consume slots as other fleets do. No implicit unlimited entitlement or silent parent/platform borrowing. Financial billing remains out of scope. The backend's ACCOUNT_AND_LICENCE_ARCHITECTURE.md defines acceptance tests.

The account kernel, scoped account/user management, platform grant editor and inventory lifecycle are implemented locally. Full endpoint migration, remaining operational feature gates, trial/grace/automatic renewal, PostgreSQL migration and production acceptance remain incomplete. Keep these design previews labelled as sample data. Further delivery remains local, with no new PRs or pushes.

Chosen direction: **01 Signature**. The other five files are alternatives for reference only.

```text
Implement the Signature design in the Smart Tracker web app.

Repository: smarttrack-web (Next.js App Router, React 19, Tailwind v4, Zustand, Mapbox GL).
API: tracpro-backend (Spring Boot). Do not change backend business logic for styling.
Reference: "01 Signature.html" (open in Chrome). It is a visual impression with sample data.
Port the visual system onto real components and real queries; never replace working behaviour
with the mock's in-memory logic. Every page in the mock maps to one route below.

1. Read first
- AGENTS.md / CLAUDE.md, package.json, layouts, middleware, session helpers, globals.css.
- Map every route to its API calls. Baseline: npm run build and npm run lint.

2. Brand and tokens
- Title "Smart Tracker", Smart Tracker logo as favicon. Copy the light and dark token block.
- Sidebar: deep-blue gradient (#132F86 → #0F2160 → #0A1338), optional light style. Brand #1D4ED8.
- Motion statuses: Moving, Idle, Stopped, Inactive. Connectivity: Online, Offline, Inactive
  (never reported). Device extra state: Online · No GPS.
- Short copy only: no taglines, no repeated counts.
- Spacing: 4/8/12/16/20/24/32px. Page gutters 20px, sections 16px; radii 8/12/14px.
- Page title 24px, card title 15px semibold, body 14px, meta 12.5px; tabular figures.
- Controls 36px / compact 30px. Visible keyboard focus, light/dark contrast.

3. Frame
- Top bar 56px: logo, divider, "Hub Page" context, search (Ctrl K, server search), theme
  switch, notifications, help, name + role, avatar. No tenant filter, no menu toggle (phones get
  a menu button). Profile menu: profile, preferences, security, sidebar style, sign out.
- Sidebar 200px / 56px rail, round toggle on its edge, no badges. Map pages open it on the rail.
- Hubs open a 200px flat panel (title, ×, items with icons) that starts on Overview.
- Routes. Hub panels stay short (max 7 items); related pages are tabs under the page title
  (shown as "Group: Tab | Tab"). The last-used tab is remembered per group.
  Dashboard · Live map · Control Center · History (in this order)
  Top bar also has an "AI Assistant" button that opens a right-side chat panel (no floating
  chat icon anywhere). It opens a bounded panel (up to 400px wide and 560px tall), with
  space above and below it; the conversation scrolls inside. It never fills the page height.
  Control Center: Overview, Vehicles, Devices, SIM cards, Vehicle groups,
    Alerts: Events | Rules, Places: Geofences | POIs
  Fuel Hub: Overview, Fuel events: Refuels | Drains & theft, Consumption, Fuel cards,
    Setup: Sensors | Calibration | Alert rules, Fuel reports
  Video Hub: Overview, Streaming, Events: Events & evidence | Priority incidents, Driver scores,
    Cameras: Cameras | Storage | Data & SIM, Insights: Analytics | Reports, Alert rules
  Maintenance: Overview, Work orders: Work orders | Job cards, Service schedules,
    Downtime & faults: Downtime | Faults, Parts & documents: Parts | Documents,
    Records: History | Reports, Automation: Alerts | Reports scheduling | Settings
  Reports: Report library (cards → report result table), Automated delivery (incl. email
    schedules), Device reports, SMS reports
  Settings · Support · Admin: Overview, Accounts, Users & roles: Users | Role profiles,
    Licences: Registry | Device consumption, Modules, Audit logs, System: Health | Platform settings (root superadmin only) | Reset hub

4. Page header (hero) on every non-map page: eyebrow (hub), title, tenant multi-select (search,
   All tenants / individual selection / Clear / Apply) feeding that page's API scope, refresh, page actions.
- Compact, unboxed headers use a 40px page icon, hub context, 24px title and a bottom hairline. Top-bar context names
  the active child page. Group/table/detail tabs share a bordered tab strip, clear selected
  surface, hover/focus states and arrow-key navigation.
- Keep title and controls on one line at desktop widths; move secondary controls into More
  when needed. On phones, title has its own line and controls scroll horizontally.
- Overview pages show operational follow-ups rather than repeating hub navigation.
- Settings has separate Organisation, Units & formats, Notifications, Map, Security and
  API keys forms. Maintenance Settings has service defaults. Both have a sticky Save changes /
  Cancel bar, dirty state and required-field validation. The HTML remembers saved values locally;
  the production port must use authorised settings APIs and user/tenant scope.

- Tenant picker: All tenants is a distinct option above the searchable list. When it is
  active, individual checkboxes remain clear. Selecting a tenant switches to explicit
  multi-selection. Clear selects no tenants; Apply commits the scope. Cancel/outside click
  leaves the current scope unchanged.

5. Tables (all list pages)
- KPI tiles that filter the table where shown; optional tabs.
- First column is the vehicle reg wherever the record has a vehicle.
- Toolbar: search, segment filter, date filter (Today/Yesterday/Week/Month/Custom with
  from-to), Filters popover, Import / Export menu (import, template, CSV, Excel, PDF), Trash
  (devices), primary Add.
- Row checkboxes + page select-all; selection turns the toolbar into a bulk bar
  (count, Select all N, page-specific actions, Clear).
- Table tabs, segment, page size, search and sorting are remembered independently per page
  across navigation/reload. Do not persist row selections. Long segment sets move into Filters
  when the desktop toolbar runs out of room. Keep table toolbars on one line at >=1280px.
- Table headers stay visible inside the scrolling table; rows are 48px. Enter opens a focused row.
- Row click opens a detail dialog: title, subtitle, status chips, field list, Actions menu,
  primary Edit. Maintenance and alert-event tables also keep a per-row ⋮ menu.
- Horizontal scrollbar shown above and below wide tables, kept in sync.
- Footer: "Showing x–y of N", rows per page, first / previous / numbered / next / last.
- Server-side search, sort, filter and cursor pagination. HTML previews use sample arrays only.
- Video Events and Priority incidents keep their full tables and add recent evidence previews
  that open the same row detail. Streaming has searchable vehicle selection, channel tiles,
  Snapshot feedback and a return link when entered from the live map. Preview media is simulated.
- Add/Edit forms have associated labels, required-field errors and prevent blank saves.

6. Dashboard (order is user-arrangeable; Arrange = drag + Save layout/Cancel; Customize = sheet
   with show/hide, reorder, Reset; persist per user)
- Fleet motion (4 solid cards) → Fuel snapshot (white band) → Status charts (Device
  connectivity pie, Device health pie, Driver allocation) → Driver intelligence band →
  Telemetry band → Video snapshot band → Fleet km summary (7D/30D/Custom area chart) +
  Recent activity (paged) → Mileage by vehicle (Today/7D/30D/Custom with date, time-of-day and
  minimum trip duration, search, Export CSV; the table has a 220px internal scrolling area,
  hidden scrollbar, sticky header and keyboard focus, no paging; rows do not extend the page).

7. Live map (map fills the page; panels float with 12px gaps)
- Vehicle list 340px, left: title + fleet-wide count, status-mode toggle (motion/connectivity; summary
  counts come from the scoped server aggregate, never from the loaded page), Filter and
  sort popover (List Vehicles/Devices, Sort Last report/Plate/Speed, Group, Fuel sensor fitted,
  camera fitted), List settings popover (tenant, show stale, coordinates, plate labels),
  search, status summary (label above count) with share bar. Rows have two lines:
  line 1 = [plate · tracker-count chip (only when >1) · hover pin] [status chip] [age];
  status chips share a fixed left edge; ages align right; pinning never selects a vehicle;
  line 2 = address (truncated) · speed km/h (right). Pin shows on hover; pinned rows first.
  No pictures, no checkboxes, no duplicate icons. Pin remains keyboard accessible.
- Phones: navigation opens as a drawer, vehicle list becomes a bottom sheet; map drawers stay
  inside the viewport. Dashboard bands use two columns so labels and values stay readable.
- Left tools column beside the list: fold, collapse list, recenter, map style (Streets,
  Satellite, Hybrid, Terrain; clusters Balanced/Rings/Off), full screen. Zoom bottom-left.
- Selected vehicle: red "Exit focus" pill; vehicle actions column (Nearby vehicles, Nearby POIs
  with radius 1–50 km, Video stream, Share location, Driver details); hover card 264px beside
  the marker (closable, reopens on marker hover): plate, Edit, motion + engine chips, device
  line, Speed / Today / Odometer / Battery, location with lat/lng and map link.
- Right tool dock 64px (foldable): Geofences, POIs, Trips | Details, Replay, Immobilize, Fuel,
  Video (disabled with a reason until a vehicle is selected).
- Drawers 360px: Vehicle details (Overview / Sensors / Device tabs), Remote control
  (Immobilize / Enable engine → password confirm via POST /api/auth/reauth, then one command with a
  per-action Idempotency-Key and the single-use X-Reauth-Token; sent to the vehicle's device), Fuel (24h-30d),
  Trips (search, period, filters incl. shortest trip km and minimum duration, rules, tiles,
  Trips / By day / By vehicle, export menu, per-trip replay/export), Geofences, POIs.
- Replay (also History page): panel with period (1h–30d or custom), six stats, stop/drive
  timeline; bottom dock with seek bar, restart, ±30 s, play/pause (Space), speed 1×–1000×,
  legend; route coloured by speed, stops A/B/C, event dots.
- Trips period/filter/rules popovers stay inside the Trips panel.
- A table detail that opens a vehicle on the live map provides Back to the originating page.
- Keyboard: Ctrl/Command+K opens search; Escape closes the top layer; Space toggles replay.
- Commands go to devices only (Devices detail → Send command / Command history; Remote control).

8. Support and platform contacts
- Support sits directly below Settings in the sidebar (and before Admin in alternative More menus).
  Header Help opens Support. It has a support request form and searchable FAQ groups for setup,
  live map, trackers, alerts, reports, fuel, video, drivers and accounts.
- Admin > System > Platform settings is restricted to root superadmins. Configure support email,
  phone, WhatsApp, operating hours and help-centre URL there. Blank channels stay hidden.
  Do not hardcode another product's contact details. In the mock, saved platform contacts are
  shared across all six designs through browser storage; production must use platform settings
  APIs with server-enforced root-only writes and safe public contact reads.
- The preview prepares requests locally and does not transmit them. The production port must
  connect submission to the support API, including pending, error and confirmation states.

9. Verify
- Light/dark, sidebar expanded/rail/hub, list collapsed, drawers open, replay, 360–1440px.
- Map instance survives page changes; tenant filter changes API scope.
- Roles see only permitted pages; hidden navigation is not authorisation.
- npm run build and lint pass. No production deployment is authorised by this prompt.
```

Preview checks (run from the design folder with its local HTTP server on port 8765):
`node _source/verify.cjs` writes screenshots and `verification/results.json` for the six
frames, Signature routes/tabs, desktop light/dark and phone layouts. The script uses the
same installed Playwright dependency as `_source/screenshots.cjs`. These preview checks
do not replace production API, authorisation, real media or accessibility testing.

## Repository build status — 11 November 2026

The first Signature build is integrated into `smarttrack-web` and `tracpro-backend`.
The detailed implementation matrix and verification limits are maintained in
`smarttrack-web/docs/IMPLEMENTATION_STATUS.md`. The specifications above remain the
target design; they must not be read as a claim that every production module is complete.

- Implemented: shared client/admin frame; compact icon headers and group tabs; browser
  theme/preferences; bounded dashboard mileage and AI; aligned vehicle rows and map dock;
  Support form and FAQ; root-admin Support contacts; settings save bars; camera event review;
  shared inventory tables; real mileage aggregation and device search.
- Contacts are authenticated reads and server-enforced root-only writes. Root settings retain
  the existing SMS provider control. Backend contact updates replace all five fields with PUT;
  blank values hide channels. Migration V30 creates the versioned platform settings table.
- Mileage uses positive recorded odometer deltas in a period of up to 31 days; insufficient
  samples show unavailable distance. Tenant filters narrow server permissions. They are only
  offered on connected views that can apply organisation scope.
- Mapbox remains supported; Leaflet/Esri is the fallback without a configured token, including
  route replay. Commands retain the existing confirmation and authorization workflow.
- All 62 design routes are registered. Reports and Maintenance scheduling use recurring
  execution queues, run history and downloadable CSV/Excel. Several other connected
  workflows still need completion and final verification.
  Licence Registry still uses the existing Billing overview;
  Device consumption currently lists device records. Dedicated licensing operations are pending.
- The complete Trips/nearby/replay specification, persistent map across Next.js route changes,
  exhaustive legacy-table/form styling, and large-fleet lookup pagination remain follow-up work.
  The assistant currently uses the client session and is not added to the separate admin session.
- Verified: production build, lint without errors, five stream lifecycle tests, eleven isolated
  backend tests, all 62 route loads, and selected desktop/phone light/dark interactions and captures.
  Browser checks use intercepted API/WebSocket fixtures and blank map tiles. Live services,
  PostgreSQL migration/query execution, actual media/commands/AI, complete accessibility auditing
  and every requested route/viewport/theme combination are not verified. No deployment was run.

The six HTML previews keep their sample data and preview-only actions. Their contact settings
remain browser-local; this repository build does not change the preview engine.

Local browser preview is now available through `tracpro-backend/start-local-preview.ps1` and
`smarttrack-web/scripts/start-local-preview.ps1`: frontend port 3000, backend port 8089,
isolated H2 file database, hardware listeners and external integrations disabled. It uses
polling locally and leaves production environment files unchanged. Login now opens Dashboard
by default. A real local sign-in, Dashboard and Support smoke test passes without console
errors. Driver role queries use the typed DRIVER enum, and root-client tenant options use
the client session rather than requiring an admin-console cookie. PostgreSQL migrations and
production services remain unverified.

## Approved navigation and History refinement

- Keep the deep-blue sidebar and existing navigation links. Use compact, standard outline
  icons, 36px navigation rows, a square chevron collapse control in the brand header, and
  independent 224px expanded / 56px rail states. The map no longer forces the main sidebar
  onto its rail. Profile remains in the top bar; no profile or language section belongs in
  the sidebar.
- The desktop brand sits in the sidebar header. The top bar contains route context, search,
  a two-button light/dark pill, a standard sparkle icon for AI, a bell notification feed and
  the account menu. Phone navigation remains a drawer.
- Fleet list: a 332px floating, content-sized panel capped to the available map height;
  the navigation icon beside the Fleet title collapses it. Remove the external right-side
  toggle; show a small map button only while collapsed to reopen it. Main navigation and
  vehicle-list collapse are independent. Keep the approved aligned two-line vehicle rows,
  status summary and phone bottom sheet.
  Empty and loading lists use content height on phones as well; reserve the 48% bottom-sheet
  height for populated lists. Empty messages must not create a large blank panel.
- History uses a compact floating filter card: vehicle, combined date-range control, Advanced
  movement/vehicle-search filters, Show history and Export. Remove decorative Summary/Logs
  tabs inside this card. Use the same form in the live-map History drawer; keep existing
  History routes, playback, export and keyboard controls working.
- These newer navigation and History requirements supersede the earlier frame/card sizing
  where they differ. The reference site's branding, account controls and language controls
  are not copied into the product.

Use relevant Lucide outline icons across pages, at a consistent stroke and size,
without a decorative boxed tile around header icons. Fuel uses a fuel pump, Cameras
a camera, Maintenance a wrench, and other pages their corresponding symbols.

Login uses concise marketing/photography on the left and one email/password form
on the right. Both fields are visible on arrival; do not add an email-only step.
Keep password visibility, validation, pending/error states and safe internal return
navigation. Use the verified production logo and Smart Tracker/Telematics wordmark
in the login box, sidebar and phone drawer. Phones show the form without the marketing
panel. The Freepik photo is compressed locally to WebP with source attribution.
Copyright names Smart Tracker Telematics unless the user supplies another legal
company name. Hide public floating chat on login. Temporary workspace network and
502/503/504 failures retry up to three attempts before showing Retry.

## Connected operational records and reports

Dashboard action cells use 14px semibold titles and 12.5px supporting links; reserve
large figure typography for actual numbers. Video snapshot keeps its camera count
prominent and uses compact Streaming, Video events and Driver scores links.

The repository build now connects SIM cards, job cards, downtime, faults, parts,
fuel-card entries, calibration, camera data plans, storage policies and maintenance
defaults to validated backend records. Create/edit/delete, atomic CSV import and
search/sort/paging preserve role and tenant restrictions. Calibration updates the
existing sensor calibration curve. Data-plan usage synchronization and automated
storage-policy enforcement remain unfinished.

Refuels, Drains & theft, Consumption, Fuel reports, Video Analytics, Video Reports,
Maintenance Reports and SMS Reports use a shared report workspace. Keep Custom
periods (maximum 31 days), tenant scope, table search/sort/status, all-matching
CSV/XLSX exports and Print/PDF. Fuel changes use at least 5 L or 5% tank capacity;
drains require review. Missing tank readings leave complete totals unavailable.
Driver consumption rates pair fuel and distance from the same trips. Video uses
received events and clip availability; maintenance selects work orders by creation
time. SMS includes only accessible device-linked messages, except root may see
unlinked platform messages in All tenants. Reports cache scoped results for 30 seconds.

Fuel and Video alert rules now persist device policies and affect real alert processing.
Fuel supports low/drop enable switches, thresholds and a whole-minute drop window
in both ingestion paths. Video supports enable/minimum severity before alert persistence;
received footage stays available. One policy per device; changes apply within 15 seconds.
Delete restores defaults. Duplicate, cross-tenant and relinking writes are rejected.

Maintenance attention now lists open work orders due by the selected period end,
including earlier overdue work, and excludes completed/cancelled work. Keep Today,
Next 7 days, Next 30 days and Custom. Dates use Africa/Lagos. Work orders enforce
tenant/personal ownership, record completion timestamps and invalidate report caches
after committed writes. API responses contain explicit fields rather than full entities.

Root role profiles define base roles plus None/Read/Write module permissions;
account module policies override them. Viewer/driver profiles cannot grant writes.
History, Fuel, Video and Maintenance require the shared Control Center directory.
Profile assignments end current sessions, and root roles cannot be replaced through
profiles. API authentication checks current database roles, enabled state and session
version. Navigation, page access, widgets, write controls and AI capabilities use the
same permissions. Reset hub requires administrator password and selected-user email
confirmation to revoke sessions or clear saved preference records, with audit history.
It does not clear another browser's local preferences. V31 is a source migration only.

Reports Automated delivery and Maintenance Reports scheduling now use persistent schedules,
an execution queue and paged history with CSV/Excel downloads. Select a connected report,
IANA time zone, once/daily/weekly/monthly recurrence, a rolling 1–31-day period and
in-app or configured email delivery. Monthly schedules retain the original day across
shorter months. Reject an initial time in a DST gap. Pause/edit/remove and Run now work;
manual runs are idempotent and stale edits require refresh. After downtime, queue one
catch-up and advance to a future occurrence. Keep immutable run configuration/files,
worker leases, tenant/role checks and permission checks before delivery. Removing a
schedule cancels future/queued work but retains history. Earlier passive report records
require explicit setup before conversion. Local preview disables email; actual provider
delivery and PostgreSQL V32 migration execution remain unverified.

Root inventory, map, telemetry, mileage and replay reads now share global fleet visibility;
tenant filters narrow it. Ordinary users retain owner/assignment/organisation restrictions.
Telemetry history applies its requested date interval with a strict 31-day maximum.
Realtime uses separate short-lived connection tickets, scoped subscriptions and per-message
device/module/session-version checks. Delivery decisions are reused per viewer for at most
TRACKPRO_REALTIME_AUTH_CACHE (default 5 s, maximum 30 s); connect and subscribe are always
checked fresh, and the capture-time ownership boundary is applied to every message. Session
revocation stops existing socket deliveries within that period. The dashboard snapshot is
reused for the same resolved scope and permissions for at most TRACKPRO_DASHBOARD_CACHE
(default 10 s); permission or scope changes take effect immediately. API requests are limited
to the database pool minus TRACKPRO_DB_RESERVED_CONNECTIONS (default 4) so ingestion always has
connections; a request that cannot start within 10 s receives 503 with Retry-After.
Tickets cannot authenticate REST. Root activation channels stay root-only. Local preview
uses polling; isolated real STOMP tests cover live delivery and revoked/foreign access.

Other unfinished workflows and verification limits remain listed in
smarttrack-web/docs/IMPLEMENTATION_STATUS.md. Route availability alone must not
be described as a complete full build.

## 12 November refinements

### 13 November security boundary

The repository build uses one request proxy, exact same-origin checks on browser writes,
HTTP-only host-only session cookies and backend refresh-token revocation on logout.
Admin identity is verified server-side; display state never authorizes an operation.
Pages render dynamically with a fresh script CSP nonce. Browser credential persistence
is removed. See docs/WEB_SECURITY.md for environment changes, checks and limitations.

- Hub overview summary rows contain three metrics. Omit the redundant destination card;
  retain the records panel's View all link. Dashboard action-card titles use 14px text
  that wraps within the tile, independently of numeric KPI typography.
- Dashboard Customize includes Sidebar colour: Blue / White. Default and Reset use White;
  Save applies and remembers the selection; Cancel leaves it unchanged. White remains
  neutral in light mode and uses dark surfaces in dark mode. Both styles support active/hover/focus, collapsed rail
  and phone drawer. Sidebar labels and rail icons use stronger weights.
- Login has a centered form hierarchy, balanced spacing and structured marketing features.
  The production logo is compressed to a direct-loaded 256px WebP (13 KB versus 202 KB PNG).
- Shared tables have a three-dot row action menu: details, supported edits/deletes,
  map/device links and module-specific actions. Menus stay inside the viewport and support
  keyboard navigation. Vehicle Groups uses the shared page header, table and native
  validated add/edit form. Legacy page conversion continues; no dummy actions are added.
- Replace generic “Open workspace” with a named destination. Use concise record labels.
- AI receives the selected tenant IDs and intersects them with authorised fleet access.
  All tenants, selected tenants and an empty selection are distinct. Conversations and
  caches are scoped per user/selection; changing scope cancels old requests and clears
  pending actions. Confirmed actions bind device IDs. Root can inspect all tenants;
  an ordinary user cannot expand access by submitting another tenant ID. New devices
  inherit the registering user's tenant. Deterministic API checks verify scoped answers
  and insight totals; external AI-provider responses remain unverified.
- Live map uses bounded, server-searched cursor pages and module-specific device licences. Runtime History searches
  scoped cursor choices and Dashboard uses aggregate queries. Trips supports server scope, 31-day periods, search,
  minimum distance/duration, status, by-day/by-vehicle grouping, paging, CSV/Excel and
  replay links. Keep period/filter/rules popovers contained inside the drawer. Missing
  odometer samples keep distance unavailable rather than manufacturing zero.
- Login uses the compact “Sign in” heading and “Access your fleet dashboard” introduction.
  Inter is hosted locally with its OFL licence; the favicon is a compressed production-logo
  derivative. The final production build passes without remote font requests.
- Vendors, Expenses, Documents, Consigners, E-lock and Tyres use the shared header, table,
  three-dot menu and validated Add/Edit forms with real, scoped PUT endpoints. Document
  downloads require access to their document record. Driver roster and Vehicle States use
  the shared scoped tables. Profile saves the display name with a sticky Save/Cancel bar.
- Earlier UI baseline (12 November): selected backend regression run: 100 tests, zero failures. Browser checks
  cover sidebar persistence/cancel/dark/rail/phone, groups actions, AI scope/history and
  login at 1440, 1366, 1024, 768, 390 and 360px. Live providers, production migrations,
  licence lifecycle, broader Settings and remaining map/legacy workflows are unfinished.

### Runtime scope and navigation update · 16 November 2026

- AI conversation identity includes account, roles, module permissions and tenant scope.
  Switching any of these remounts the conversation, cancels the old request and resets pending actions.
- Camera events and live-map remote tabs display results only for the current selection and scope.
  Remote-tab requests are cancellable and polling does not overlap an in-flight request.
- History reads device/date/autoplay parameters through client navigation; changing the link
  resets its workspace. Selecting another device in the live-map History panel preserves its date controls.
- Verification: backend 525 passed, zero failures/errors, 8 PostgreSQL/PostGIS checks skipped
  locally and required in CI; strict full-source lint, TypeScript and 22 web unit tests pass.
  The production standalone build passes; targeted browser checks for these state changes pass. Full populated role/action acceptance remains open.


### Browser acceptance corrections · 16 November 2026

- The AI top-bar button opens through controlled state; first clicks must work before conversation effects finish mounting. Suggestions use theme surfaces and 12.5px text.
- History Play/Pause, restart, speed, replay and range controls use shared theme tokens. Labels/icons remain readable in both themes; the controls and AI suggestion buttons meet 4.5:1 contrast in the browser checks.
- Leaflet teardown stops animations and clears map/layer references. CSS zoom animation is disabled to prevent callbacks after route removal; tracked pan/fly operations remain available.
- Tenant administrators can load the scoped dashboard insights list. Viewer dashboards do not request or show manager-only insights. Foreign account selection and platform-health access remain denied to tenant administrators; detailed action/role acceptance remains open.
- Latest acceptance: 57 checks passed, including 48 views at six widths in both themes, with zero console/page errors. Scope, account-role switching, delayed response rejection, History links and repeated replay-to-map navigation pass. API/provider fixture boundaries and the complete outstanding production scope are recorded in REMEDIATION-REPORT.md and REMEDIATION-PLAN.md.


### Workflow, paging and geocoding corrections · 16 November 2026

- Vehicle edit/archive: the web proxy forwards the user session; the backend enforces DEVICE_MANAGE in scope. Edit and Archive appear only for roles that can manage devices. Delete is presented as "Archive vehicle" in the shared confirmation dialog; recorded history is preserved.
- Engine control: immobilise/enable requires re-entering the current password. The backend issues a 120-second, single-use confirmation bound to user, vehicle and action and rejects control requests without it (configurable for legacy mobile clients). One Idempotency-Key is generated per user action and reused on retries; the camera relay route forwards the client's key.
- Shared dialogs: browser confirm/alert prompts are replaced by the shared Signature confirmation dialog across the map, admin devices, saved routes, schedules, scheduled reports, vehicle groups and camera relay.
- Live list: motion (Moving, Idle, Stopped, Inactive) and connectivity (Online, Online · No GPS, Offline, Inactive) modes. Counts are fleet-wide from the scoped dashboard snapshot (fleet.onlineNoGps); page counts are shown only as a labelled fallback.
- Reverse geocoding: browsers never call the map provider for addresses. GET /api/geocode/reverse proxies an authenticated backend lookup that rounds to 4 decimals (~11 m), caches in Redis and the geocode_cache table, rate-limits provider calls, and returns 204 when the provider is not configured. Only the selected or open vehicle is resolved; the client de-duplicates rounded coordinates.
- Paging: fleet-ledger, driver, vehicle-state and record GET proxies request one bounded server page (size ≤ 200, allow-listed sort) instead of looping or hard-coding 100 rows. Record kinds without backend search hide the search box.
- Theme: the top-bar pill is the only theme control. Admin access proxy accepts only the existing profile/reset operations; the unused client organisations proxy was removed. Support email is support@smarttracker.cloud everywhere; the login form side has a visually hidden page heading.

### Summary cards, filters and tenant selection · 21 November 2026

- Primary metric cards across hubs, fleet registers, places, alerts, fuel, administration and
  report summaries use deep semantic fills with white labels, values and icons, matching the
  dashboard motion row's colour depth. Keep these fills deep in both themes; general dark-mode
  accent colours are not suitable as metric backgrounds. Hover darkens slightly. Selecting a
  summary card adds no outline, ring or inset shadow; keep its filter action and pressed semantics.
  Keyboard focus remains visible. Loading retains the fill and label. Dashboard lower bands
  and chart/content cards use the plain theme surface (white in light mode, dark in dark mode).

- Vehicle, device and SIM summaries keep their labels and status colours during loading.
  Show an ellipsis while loading, actual zero for a successful empty result, and an
  unavailable marker with Retry counts on failure. Never leave empty white skeletons
  indefinitely or substitute zero for an unsuccessful request. Counts follow the current
  account, permissions, tenant scope and supported table search/filters; ignore old replies.
- Vehicle/device aggregate SQL groups projected motion/connectivity aliases. SIM inventory
  has a scoped summary endpoint for total, active, inactive, expired, duplicate numbers and
  invalid carriers. Places and Geofences use the same labelled summary-card treatment.
- Vehicle/device/SIM filters live in a compact table-toolbar popover. Draft changes apply
  only with Apply filters; Cancel/Escape dismiss them. Clear resets applied filters. Search,
  sort and page size remain when filters change; reset the table page and row selection.
- The tenant picker has no visible heading and no Previous/Next controls. All tenants is a
  separate option above the account list. Search and the Clear/Apply footer stay visible;
  only the account list scrolls, loading further bounded server pages automatically.
  Search resets the list; changing the draft does not alter scope until Apply. Clear means
  an explicitly empty selection, distinct from All tenants. The menu stays inside the
  viewport and above table/hero containers in both themes and on phones.
- Page heroes use the relevant page icon, concise hub/group title, selected tabs and useful
  actions. Overview headings identify their hub. Control Center, Video Hub and Maintenance
  show real operational metrics rather than a large destination-only summary tile.
  Settings/form pages do not gain filler cards. Phone KPI grids use two columns, with an
  odd first tile spanning the row, to avoid unnecessarily tall stacks.
