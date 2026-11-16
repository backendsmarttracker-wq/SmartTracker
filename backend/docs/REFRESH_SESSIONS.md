# Refresh token families

Local changes only; no additional pull request, CI run or deployment has been requested.

Every new login starts a random refresh family. Rotation preserves that family and permanently consumes the old token. There is no process-local grace cache or recoverable refresh credential stored in memory after the request.

Refresh and logout lock the account row before the token row. This serialises rotations across API instances and prevents a simultaneous replay from minting another active descendant. Reuse revokes active tokens in the family and increments the account's token version, invalidating existing REST and socket credentials through their existing version checks. The rejection exception explicitly commits these security changes. Other families cannot reuse old access tokens, but may refresh to obtain the new account version.

Logout revokes the whole presented family, including when an already-rotated ancestor is supplied, and increments the account version. Unknown tokens disclose no account information. Expired unused tokens cannot rotate.

## Compatibility

Clients must serialise refresh requests per session. Repeating a consumed token is a replay and signs that session out; automatic request retries must not repeat a completed refresh. The web proxy currently coalesces refresh within one process, but multi-instance coordination and browser retry behavior still require contract verification. Existing mobile clients must follow the same rule before rollout.

V34 groups legacy refresh rows by user ID because the original family identifier was not stored. Thus one legacy replay conservatively revokes all legacy refresh sessions for that user. New logins are independent families. The additive family column is populated before becoming mandatory and is indexed for active-family revocation.

## Verification and rollback

`RefreshFamilyIntegrationTest` uses actual Spring transactions, JPA queries and row locks in a new H2 database, without reading application settings. It covers committed replay revocation, unrelated family preservation, logout via an ancestor, expired/unknown tokens, simultaneous refreshes and null-organisation driver scoping. PostgreSQL-specific migration and locking verification remain pending; the isolated PostGIS CI migration test is updated to expect V34, but has not been executed for these local changes.

No new environment variable is introduced. Keep V34's additive schema and revocations if rolling back the application. Do not restore the old grace cache as a security workaround. A release should require fresh login rather than trying to recover consumed tokens.
