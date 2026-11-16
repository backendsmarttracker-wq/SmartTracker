# Tenant and origin access controls

Work is local pending client review. This change depends on the configuration security branch. No additional pull request or deployment is being created.

`TenantAccess` resolves the current database account and organisation for device, driver and organisation queries. Missing organisations cannot match another personal account. Scorecard endpoints and manual SMS activation now call it before reading or mutating protected objects. Existing scoped driver, fleet record and realtime checks remain in place. Migrating every endpoint to this mechanism remains open.

`WorkspaceAccessService` denies unclassified routes to non-root accounts. Its explicit module map is not a substitute for object scope. `EndpointAccessMatrixTest` discovers controller mappings without starting database or network clients and writes `target/endpoint-access-matrix.csv`. The tracked CSV records the reviewed route classification; it does not assert that every handler has integration coverage.

| Role | Admin routes | Module read | Module write | Object access |
|---|---|---|---|---|
| SUPER_ADMIN | Allowed | Allowed | Allowed | Global, audited where implemented |
| ADMIN / FLEET_MANAGER | Denied | Subject to module policy | Subject to module policy and method guards | Own organisation or explicitly assigned device |
| VIEWER / DRIVER | Denied | Subject to module policy | Denied except explicitly permitted personal preferences and read-only assistant requests | Own organisation or explicitly assigned device |
| Anonymous | Denied | Denied | Denied | Only explicitly public authentication, health and verified callback contracts |

Admin routes intentionally require SUPER_ADMIN even where a method annotation also mentions ADMIN: the global boundary remains stricter. HTTP and STOMP authenticate using current database roles and session version, rather than trusting stale JWT role claims.

## Configuration and rollback

`TRACKPRO_ALLOWED_ORIGINS` is a comma-separated list of exact HTTPS origins, required in production. No wildcard, path, credentials or trailing empty member is accepted. Local development defaults to localhost:3000. Preview origins require explicit entries. Both native and SockJS registrations use this list, as does HTTP CORS. Native device clients without a browser Origin still require a signed CONNECT credential.

Retain exact origins if reverting application behavior. Do not restore wildcard access. No database migration belongs to this change.

## Verification limits

Unit and framework-level tests cover origin rejection, denied scorecard/activation access before side effects, unknown-route denial, current role/session checks, and existing scoped driver and fleet record behavior. A live end-to-end socket connection and every route/role/object integration combination have not been exercised. Global realtime compatibility destinations remain delivery-filtered; replacing them with tenant destinations is still open.
