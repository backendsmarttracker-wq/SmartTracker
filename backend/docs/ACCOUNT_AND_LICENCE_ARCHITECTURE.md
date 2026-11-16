# Smart Tracker account and licence architecture

Implementation contract, clarified by the owner on 13 November and updated 15 November 2026. Canonical account hierarchy, conserved inventory, finite-seat trials, root-controlled grace and opt-in stock-funded renewal are implemented locally. Current verification and remaining gates are recorded at the top of REMEDIATION-REPORT.md. No deployment is implied.

## Account hierarchy

```mermaid
flowchart TD
  R[Root superadmin: platform owner] --> P[Delegated platform administrators]
  P --> T[Tenant accounts]
  T --> S[Tenant subaccounts]
  S --> C[Further child accounts within a bounded tree]
  T --> U[Tenant users and role profiles]
  S --> V[Subaccount users and role profiles]
```

Accounts and people are different entities: a subaccount is a child organisation with its own assets, users and entitlements. Additional tenant users are not themselves subaccounts. Existing `OrganisationEntity` is the account migration starting point; add an explicit parent relationship and enforce a cycle-free, bounded hierarchy. Keep control-plane privileges separate from owning a fleet account. A platform-owned operational fleet must be an explicit account, subject to the same asset and licence accounting as any other fleet.

| Layer | Authority | Boundary |
|---|---|---|
| Root superadmin | Highest, protected platform owner; appoint/revoke platform admins; platform configuration, support contacts, security policies, licence catalogue and inventory issuance | Cannot be demoted, deleted, reset or impersonated by a lower role; owner recovery is an explicit audited operator procedure |
| Platform administrator | Root-granted operational capabilities for tenant provisioning, support, users, devices and licence distribution | Cannot create another root, alter root-only settings, raise its own authority or exceed granted capabilities/account scope |
| Tenant account administrator | Own account and authorised descendants; users, delegated roles, assets and licence inventory within that tree | No parent, sibling, unrelated tenant or platform privileges; cannot delegate permissions or entitlements it does not hold |
| Tenant subaccount administrator | Its own account and permitted descendants; independent users/assets where delegated | Parent limits remain ceilings; no upward or sideways access, implicit root access or unrestricted licence borrowing |
| Manager, viewer, driver and custom profiles | Functional permissions intersected with account and device scope | A role/profile can restrict an account capability, never expand the account tree or create platform authority |

Use explicit platform roles and capabilities. Never infer a platform administrator from a missing organisation, a null parent, a particular email/domain, or a frontend route. Preserve legacy ADMIN users as tenant-scoped until an owner-approved mapping says otherwise; do not automatically promote them. Resolve current role, account membership, module policy, licence entitlement and session revocation on the server.

An authorised parent administrator can select Own fleet, an allowed child, or All managed accounts. Platform operators may select All tenants only within their delegated scope. Validate every submitted account ID; an invalid explicit selection must fail rather than silently widen to a parent or global view. Reads may aggregate authorised accounts with bounded queries. Writes require one explicit target account and a capability check. Cache keys, AI, jobs, exports, reports and realtime destinations must bind the resolved scope. Reparenting, suspension and access changes invalidate cached scope and sessions. Impersonation reduces the effective scope and is time-limited and audited.

## Licence architecture

The closed catalogue is **Basic + AI**, **Video + AI**, **Advanced + AI**. There is no standalone Basic or separate Fuel plan. All three include tracking, history, reports, maintenance and AI; Video + AI adds video, and Advanced + AI adds fuel and video. Account plan text is metadata, not a device entitlement grant.

The protected default fleet account is named **SmartTracker**, separate from the protected root identity. V39 preserves existing customer ownership, assigns known owner-account links where possible and places genuinely unassigned devices in SmartTracker. Normal creation and return-to-inventory paths use that account rather than null ownership. The default account cannot be deleted, suspended or reparented. Operational devices in it still consume ordinary licence seats.

V40 adds typed licence packs and conserved slots. Issuance is root-only; delegation moves existing unused slots and does not mint inventory. Device assignment requires inventory in that device's account. Finite terms start on assignment, repeated assignment cannot restart time, release preserves only unused time, renewal consumes a new seat, and revoked inventory cannot regenerate usable time. Revocation reaches delegated packs. All writes append audit events within the same transaction. There is no payment gateway, fabricated price, automatic parent borrowing, automatic trial/grace grant or hidden root entitlement.

Local implementation now includes scoped account/user APIs and detail tabs, explicit platform-user creation and root capability editor, tenant-facing account management and licence inventory/delegation. Ancestor suspension revokes descendant sessions; reactivation does not revive old tokens. The root administration gateway remains protected, while Settings uses normal authenticated account-scoped APIs. Inactive ancestry blocks licence mutations. The latest backend suite has 451 tests with zero failures/errors and two external database checks skipped. Browser parent/child creation, scoped users, tenant licence delegation/assignment, suspension and explicit platform grants passed after request-contract fixes. Nineteen focused tests passed after the final device-write ancestry guard. PostgreSQL V37–V43 execution, full feature/report/AI/realtime gate coverage, automatic renewal/trial/grace policy and physical/provider checks remain open.

Separate catalogue, inventory, delegation and device activation. Implement these as typed relational records with constraints and indexed scope, not editable JSON records whose status is trusted as entitlement.

| Component | Contract |
|---|---|
| Plan catalogue | Stable keys, display names, base tracking type, independently controlled AI/module entitlements, permitted durations and enabled/retired state. Define Smart Tracker's actual catalogue from its product requirements; no imported pricing or customer data |
| Inventory pack | Issuer, owning account or explicit platform inventory, plan/version, original quantity, remaining capacity, valid duration, state and provenance |
| Delegation | Atomic allocation/split from an available source into a descendant account, preserving origin, plan, duration and quantity. Child allocation cannot mint capacity or take another tree's stock |
| Device slot | One explicit active allocation per chargeable device; bound account, source pack, plan, activation/start/end dates, status and renewal history |
| Lifecycle | Unused/assigned inventory is separate from active device time. Device states distinguish active, grace, expired, suspended, revoked and trial. Missing dates never silently mean unlimited |
| Reclaim/release | Reclaim only unused delegated capacity. Device release is idempotent, preserves remaining service time and cannot turn a revoked/expired entitlement into a fresh term. Do not remove capacity still in use |
| Renewal | Manual and opt-in automated renewal consume available stock exactly once. Early renewal extends an unexpired term; lapsed renewal follows the configured account calendar. Record old/new dates and source stock |
| Entitlement checks | Shared server policy for ingestion, device creation/import/move, tracking, history, fuel, video, AI, reports and remote commands; account status, role and object scope remain separate required checks |
| Audit and reconciliation | Append-only issue/delegate/consume/release/renew/revoke events, idempotency keys, locked quantity updates, conservation checks and repair reports without automatic destructive changes |

Account-owned inventory is preferred. A child with its own administrator and licence pool does not silently borrow from its parent or the platform. A managed child without an independent pool may draw only from an explicitly delegated ancestor chain; stop before unrelated/platform inventory. Parent overrides must be deliberate, bounded and audited. Platform-owned fleet devices consume real slots; control-plane privilege is not an implicit operational licence exemption.

Trial accounts require issued seats with explicit finite terms, ordinary plan modules and account/ancestor device caps; trial status grants no implicit free or unlimited access. Account lifecycle is configured in Plans. Grace defaults to zero, is root-controlled and bounded to 30 whole 24-hour days after the UTC expiry instant. Automatic renewal defaults off; a scoped administrator may opt in with a 0–60 day lead, capped at half the current term. It consumes full-term same-plan stock held by the same account, with current approval and ancestry checks. Settings do not implicitly inherit or charge another account. Revocation and inactive ancestry override grace. APIs expose expiry, accessUntil and Active/Grace/Expired/Revoked/Invalid states; UI formats those instants for display.

Migration must inspect existing Smart Tracker plan/organisation/device records, map legacy entitlements explicitly, preserve historical dates and allocation provenance, and report ambiguity. No invented backfill dates, automatic unlimited licences, negative stock or blanket expiry resets. Reversible migrations and a dry run on disposable data are required.

## Acceptance

Test root protection; delegated platform actions and denied elevation; tenant/child/descendant access; denied parent/sibling/unrelated access; absent account and invalid picker scope; impersonation and reparent revocation; and scope across REST, realtime, AI, reports, caches and jobs.

Test concurrent last-slot claims; allocation quantity conservation across splits/delegation/reclaim; duplicate/retried commands; partial-use and revoked packs; moves/deletes/reactivation; leftover time; trial limits; renewal dates at timezone/DST boundaries; expiry/grace/disabled states; missing dates; feature gates; and every bulk path. Generate a route × role × account × object × licence matrix and verify matching UI and server behavior.

Account hierarchy, licence inventory/delegation and lifecycle are explicitly in scope. Payment gateways, invoices, commissions, reseller pricing and financial billing remain out of scope unless separately requested. New database technologies, backend rewrites and current-production access remain out of scope. Existing root-only admin boundaries stay restrictive until their replacement capability checks are implemented and tested; the new hierarchy is not yet claimed complete.

Maintenance follow-up: Work orders and Maintenance history/due reports use canonical descendant scope. Writes require an active account tree and, when linked, a maintenance-enabled device licence; historical records remain in their original account scope. AI-created work uses the same service and locked confirmation proposals. Tenant selection and account form choices use bounded server search. Broader AI read/insight, realtime and Video/Fuel report gates remain incomplete.

Realtime follow-up: outbound STOMP telemetry, location, fuel and alerts use the canonical current account tree and device licence on every delivery, including root fleets. Fuel alerts require fuel permission and entitlement. Per-device destinations must match payload device IDs. Driver-score events validate the account, driver, trip and video entitlement. Verified socket actors are resolved from the database without relying on an HTTP security context; legacy signed mobile API tokens remain supported. Ten channel tests, four delivery-service tests and a database-backed asynchronous issue/assign/revoke test passed. Latest full suite: 451 tests, zero failures/errors, two external database checks skipped. Real WebSocket transport under load, fan-out cost, cross-node invalidation, durable publication, provider/hardware acceptance and the remaining endpoint families remain unverified.


## Report, AI and vehicle-capacity checkpoint · 14 November 2026

This checkpoint supersedes older pending descriptions for these specific paths. Work is local; no PR, push, production connection or deployment occurred.

| Area | Changed | Verification and remaining limits |
|---|---|---|
| Reports | Fuel sensors, video cameras and SMS identities use canonical descendant scope and current device entitlements, including root fleets. Fuel-only permissions are enforced for fuel reports. Foreign gateway/driver links cannot enrich results. Video analytics use database aggregation. | Real H2 HTTP tests cover child-account reports, multi-tank readings and immediate disappearance after licence revocation. Synchronous source is limited to 1000 registry devices; fuel trips to 1000; raw event/SMS rows to 10000. Oversized requests fail explicitly instead of returning partial totals. Queued large exports and PostgreSQL plans remain open. |
| AI tools and results | Fleet tools use the licensed vehicle scope, batched latest status, actual multi-tank sensor readings and shared Maintenance queries. Cache identity changes with plan permissions. Insight list/detail/ack recheck scope and feature eligibility before returning cached content. | Unit and HTTP tests cover scoped reads, missing tanks, feature downgrade and acknowledgement boundaries. Legacy background insight generation still needs bounded scheduling, producer-scope and lifecycle reconciliation; this is not full AI pipeline acceptance. |
| Vehicle capacity | Registration, bulk import, transfers, accessory detachment/type changes and quarantine approval check configured account and ancestor limits under shared tree locks. Fuel sensors and attached cameras do not consume vehicle slots. Foreign or disabled user assignments fail. | Tests cover ancestor limits, batch rejection, concurrent final-slot claims, transfers and registration APIs. Existing overage may remain, but growth is blocked. Browser fixtures explicitly configure enough capacity. Vehicle-to-accessory conversion is rejected while attached children remain. Full PostgreSQL concurrency remains unverified. |

Latest complete backend regression: **451 tests, zero failures/errors, two external database checks skipped**. The skipped checks require disposable PostgreSQL/PostGIS; H2 is not a substitute. The frontend runtime did not change in this checkpoint; its prior 22 passing unit tests and production build remain the applicable evidence.

Release gates remain: two unresolved Spring MVC dependency findings, owner map-token rotation, PostgreSQL/PostGIS migrations and plans, complete route/role/licence acceptance, background jobs and durable ingestion/delivery, provider/hardware integration and new-server rollout. Trials/grace/automatic renewal are not implemented. No production-ready claim is made.
