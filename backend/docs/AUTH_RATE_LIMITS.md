# Authentication abuse controls

Login and refresh use shared Redis counters, rather than process-local counters. IP keys are hashed; login account keys are hashes of a trimmed, lowercase email. Refresh account limits use the stored token's account ID, so rotating tokens cannot reset the account budget.

| Budget | Limit per minute |
|---|---|
| Login per peer IP | 30 |
| Login per account | 10 |
| Refresh per peer IP | 120 |
| Refresh per account | 60 |

After five failed logins within the one-hour failure window, a lock starts at 30 seconds, doubling up to 15 minutes. A valid login clears failure/lock state, but does not reset request budgets. Counter creation and expiry, and progressive lock creation, use Redis scripts. These scripts target the existing standalone Redis deployment. A Redis outage blocks authentication with 503; exhausted budgets return 429 with a retry hint. Existing valid access tokens continue through their usual authentication checks.

Only the already-validated loopback H2 local-preview profile can bypass Redis. Production cannot enable that profile. No new environment variables are introduced.

Peer IP comes from the servlet connection. No arbitrary X-Forwarded-For header is trusted. Until a reviewed trusted-proxy configuration supplies the actual client address, a web proxy's users share its peer-IP budget. Operator confirmation and representative traffic testing are required before rollout; edge limits must also protect the public frontend login handler.

The local tests verify controller gating, normalised account keys, lock checks, account-based refresh budgets and failure-closed behavior with a mocked Redis client. Actual Lua execution, expiry and multi-instance behavior on a disposable Redis are still to verify; these tests do not claim to measure them.

Roll back by restoring a reviewed authentication artifact while retaining fresh secrets and the refresh-family schema. Do not configure an unlimited fallback when Redis is unavailable.

## Audit records

Successful credential verification, failed login, refresh reuse and logout append structured security events in independent transactions. Failed authentication cannot roll back its audit record. Event details never contain passwords, token values, email addresses, headers or request bodies. Unknown-account attempts have no account ID; known-account events carry the internal UUID.

An MVC interceptor records device mutations, remote commands and admin mutations with actor, target UUID when present, handler name and HTTP outcome. It records completed handler calls, including handler denials. Rejections before MVC dispatch, broker commands issued outside HTTP, and separate background actions are not covered by that interceptor. Audit database write failures after an action completed cannot undo that action; monitoring and durable outbox coverage remain open. PostgreSQL V33 enforces append-only UPDATE/DELETE behavior; local H2 tests verify independent commit semantics, not the PostgreSQL trigger.
