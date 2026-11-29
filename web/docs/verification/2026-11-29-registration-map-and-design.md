# Registration, calibration, live map and public design

Standalone vehicle/device registration now requires an available licence owned by its account. The vehicle and device forms use a searchable licence picker, explain missing inventory and allow inventory refresh. Individual registration, CSV imports and admin bulk registration enforce the requirement on the API. Linked accessories continue to inherit their tracker's entitlement. Licence assignment and device creation commit together.

Fuel calibration has an editable raw/litre table in the Calibration form, record details and raw sensor setup. CSV import accepts the manual's raw/litres header and measured pairs. Validation rejects missing, nonnumeric, decreasing or out-of-range points and accepts 2–256 points.

Sign-in and the workspace root open `/app/map`. Existing `/app/devices` links redirect with their query parameters preserved. Navigation and vehicle links use the canonical map route. Fleet batches display as they arrive; recent responses reuse the existing actor/permission/account-scoped cache. Background refreshes do not overlap or erase the displayed fleet on network errors. Infinite scrolling does not restart an in-progress fleet load. Vehicle shadows and the alternate renderer's pulse halo are removed.

The public home page and login have a coordinated navy/blue visual design, responsive layouts and product previews explicitly labelled as illustrative data. The home page uses lightweight product illustrations instead of its former animated background and counters.

## Verification

- Backend: 949 cases covered by the merged full suite and the targeted tracker-replacement fixture recheck; the final reports contain zero failures/errors and 18 environment-dependent skips. Skips cover disposable PostgreSQL/PostGIS acceptance and external encoder/transcoder dependencies; this run does not claim hardware or database-migration acceptance.
- Web: 49 tests passed, full ESLint passed, TypeScript and Next.js production build passed.
- Chromium against the production build: licence dropdown inside vehicle/device modals, required licensed registration, phone dialogs, calibration table payload, legacy map deep links, default sign-in destination, desktop/phone home and login, phone navigation and horizontal overflow checks passed. No page errors were recorded. Home-page logo and industry images were separately verified as loaded.
- Production telemetry lookup diagnostic: approximately 6 ms against 1.37 million telemetry rows. No parity claim is made from this single query measurement.
- The audited licence repair was dry-run with rollback, then committed using existing account-owned Advanced + AI inventory. One tracker was assigned; the subsequent check found zero unlicensed standalone trackers. No inventory was minted or existing assignments replaced. The reusable repair script is `deploy/db/assign-unlicensed-devices.sql`; it requires an explicit protected owner ID and apply flag.

The functional flows were checked against the Fuel Monitoring Hub, Video Hub and System user manuals supplied for this release.
