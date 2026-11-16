# Smart Tracker web

Next.js 16 / React 19 fleet workspace and same-origin API gateway. Runtime API credentials stay on the server. Never put signing keys or provider secrets in public environment variables.

## Development

Use Node.js 24 and npm install, then npm run dev. Configure TRACKPRO_API_BASE_URL for the explicitly selected backend. Supply disposable local-preview credentials privately. No default production login is supplied.

## Verification

Run npm run lint -- --max-warnings=0, node --test tests/*.test.mjs, npx next typegen, npx tsc --noEmit and npm run build.

The build produces standalone output. Docker copies the standalone server, public and generated static assets and runs as UID/GID 65532 in a minimal Node.js 24 distroless runtime. CI builds deployment images; image creation does not verify provider delivery or production infrastructure.

The route and interaction contract is in design-reference/Implementation Prompt.md. Edit prototypes through design-reference/_source/core.html and rebuild; keep 00 Start Here.html aligned with _source/start.html.

See REMEDIATION-PLAN.md and REMEDIATION-REPORT.md for actual evidence and remaining acceptance work.
