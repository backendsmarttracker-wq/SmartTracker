# Secure startup and owner provisioning

These changes are for a fresh, operator-provisioned environment. No current production access or deployment is part of this work. Removing fallback credentials is intentionally fail-closed: provision fresh values before starting the application.

## Required environment changes

| Variable | Requirement |
|---|---|
| TRACKPRO_JWT_SECRET | Fresh cryptographically random bytes, at least 32 bytes, encoded as Base64. Never reuse a value from an example or an old host. |
| TRACKPRO_JWT_KEY_ID | Non-secret identifier for the active key; default identifier is current. Tokens now require a known key ID. |
| TRACKPRO_DB_URL / TRACKPRO_DB_USER / TRACKPRO_DB_PASSWORD | Explicit application database connection and distinct non-superuser role. |
| TRACKPRO_DB_MIGRATION_USER / TRACKPRO_DB_MIGRATION_PASSWORD | Separate Flyway owner credentials. Production startup requires them. |
| TRACKPRO_REDIS_PASSWORD | Required in prod. |
| TRACKPRO_MQTT_USER / TRACKPRO_MQTT_PASS | Required when MQTT is enabled in prod. |
| TRACKPRO_TRACCAR_USER / TRACKPRO_TRACCAR_PASSWORD | Required when camera gateway streaming is enabled in prod. |
| SMS_PROVIDER | termii, africastalking or none. none disables SMS without claiming delivery. |
| TERMII_API_KEY | Required for the enabled Termii provider in prod. |
| AT_API_KEY / AT_USERNAME | Required for the enabled Africa's Talking provider in prod. |
| SMS_WEBHOOK_SECRET | Required with an enabled SMS provider in prod. |
| RESEND_API_KEY / RESEND_WEBHOOK_SECRET | Required when email is enabled in prod. |
| TRACKPRO_GEOCODE_MAPBOX_TOKEN | Optional server-only reverse-geocoding token. Blank disables the provider; the endpoint then returns 204. Never expose it to the browser. |
| TRACKPRO_CONTROL_REAUTH_REQUIRED | Defaults to true. Immobilise/mobilise require a password-confirmation token (X-Reauth-Token). Set false only while legacy mobile clients lack the reauth flow. |

Required values are validated before application clients/listeners are created. Missing-variable diagnostics name the variable, not its value. Key validation rejects malformed/short/obvious sample or repeated-byte material; no validator can prove an operator used a cryptographically secure generator. Generate secrets privately through the operator's approved secret manager and do not paste them into shell arguments, issues, tests or logs.

Actual role privilege verification and database bootstrap are a separate review item. Checking a configured username does not prove the database role lacks elevated privileges. Callback startup checks likewise do not replace callback signature/replay enforcement tests.

## Key rotation

New tokens carry the configured key ID. Both REST and realtime tokens select a verification key by that ID; unknown/missing IDs, wrong purpose, issuer, signature or expiry are rejected. Older ID-less tokens must sign in again after this security release. Existing mobile clients may still use newly issued access tokens for STOMP; no anonymous fallback is added.

1. Generate a fresh active key and a distinct non-secret ID in the new environment.
2. To retain unexpired tokens from an already key-ID-aware release, retain the retiring verification key in an operator-owned external properties file using `trackpro.security.jwt.previous-keys.<retiring-id>`. Load it through Spring's external config support. The file must be private and must never be committed.
3. Issue new tokens with the new active ID. Verify that only the intended previous IDs are accepted.
4. After the maximum old access-token/ticket lifetime and clock-skew allowance, remove the retiring entry and restart using the reviewed release procedure. Test rejection of the retired ID.
5. If a key is compromised, omit it immediately; preserving overlap would preserve attacker access. Revoke affected sessions/refresh credentials through the separate session recovery procedure.

The local-preview profile generates an ephemeral signing key if none is supplied. It is limited to H2 and loopback binding, refuses prod/dev/test profile mixing with prod, and is not a deployment configuration. Preview sessions end when an ephemeral key changes.

## One-time owner command

Normal/dev/prod restarts seed reference roles only, never an owner account. A local-preview H2 seed remains isolated to that profile. For a fresh migrated database, use the approved runtime artifact:

```text
java -jar <approved-artifact.jar> create-owner --credentials-stdin
```

Feed two lines, email then password, from an approved secret-manager/stdin mechanism. Neither credential needs to appear in process arguments or saved scripts. Do not type the input into an echoing terminal, use inline shell literals, or enable pipeline tracing. The older `--email=<named-owner-email> --password-stdin` mode remains available; do not combine modes. Password arguments are always refused. New owner/admin passwords require at least 15 Unicode characters and at most 72 UTF-8 bytes for the current BCrypt implementation. Existing passwords are not rewritten. The minimum follows current password-only sign-in guidance in [NIST SP 800-63B-4](https://pages.nist.gov/800-63-4/sp800-63b.html); this length change alone does not claim complete NIST compliance. No operator-specific credentials are shipped or seeded by this repository.

The CLI starts a minimal non-web context with no component scan of tracking listeners, schedules, SMS or media providers. It refuses an existing owner and refuses automatic promotion of an existing email. A locked reference-role row serializes creation attempts. Success inserts the owner, role link and append-only OWNER_CREATED audit record in one transaction, then closes the command context. Failed attempts leave no partial owner. Routine admin APIs cannot create, disable or delete a root owner. Account provisioning against the approved target database remains an operator step; tests use disposable fixture databases only.

V33 creates the security audit table and blocks UPDATE/DELETE through a trigger. It must be tested on disposable PostgreSQL before any release; H2-only tests do not validate that PostgreSQL trigger. Follow-up audit work covers authentication and operational actions; this PR does not claim that whole audit program is complete.

## Rollback

Keep fresh secrets and explicit configuration when rolling application code back. Never restore insecure default values. V33 is additive; retain its audit data. Do not automatically delete users, reverse owner creation, repair Flyway, or restore a database as an application rollback. Choose a compatible artifact and operator-reviewed schema decision. No scripts in this document are executed against a server by the remediation session.
