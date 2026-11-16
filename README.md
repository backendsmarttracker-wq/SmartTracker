# Smart Tracker

Fleet platform source: `backend/` contains the Java 17 / Spring Boot API and tracking services; `web/` contains the Next.js fleet workspace and same-origin gateway.

See each component README for development and verification. Runtime secrets are supplied privately, never committed. The protected owner is provisioned privately. This repository starts with a fresh history and excludes local credentials, generated output and private audit notes.

GitHub Actions runs backend acceptance against disposable PostgreSQL/PostGIS, frontend lint/type/test/build checks, and secret/dependency scans. PostgreSQL checks must execute without skips before database acceptance is claimed. Existing remediation plans and reports distinguish implemented work from unverified provider, hardware, load and infrastructure checks.

No current production server access or deployment is authorised by this source publication. New-server rollout requires the owner-provided host and named sudo account. No automatic pull requests are enabled.
