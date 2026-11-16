# Browser-visible configuration audit

All source `NEXT_PUBLIC_*` reads are limited to these reviewed variables:

| Variable | Browser purpose | Classification |
|---|---|---|
| NEXT_PUBLIC_API_BASE_URL | Live WebSocket origin in fleet, alerts and admin device views | Public origin only; no embedded credentials, path, query or fragment. HTTPS except local loopback tests |
| NEXT_PUBLIC_MAPBOX_TOKEN | Map and route rendering | Browser-scoped public token only. Rotate the historically published token and restrict the replacement by production URL in the provider account |
| NEXT_PUBLIC_LIVE_WEBSOCKET_ENABLED | Explicit live connection feature flag | Non-secret boolean |
| NEXT_PUBLIC_ENV | Legacy local environment label; no current source reads | Deprecated non-secret enum, retained only for existing local configuration compatibility; remove from operator templates when unused |

`next.config.ts` validates the reviewed names and values during build/start. Unreviewed public names, private map tokens, embedded credentials and insecure remote origins fail without echoing their value. No server credential, cookie token, signing key, database setting or admin secret is permitted in a public variable. New public names require review and tests before this allow-list is extended.

Server requests use server-only `TRACKPRO_API_BASE_URL`, validated by `serverBackendUrl.ts`. Runtime secrets must not be copied into Next's `env` configuration or returned through API responses. Public values are compiled into the browser bundle; changing them requires a rebuild, as described by the installed Next.js environment-variable guide.

Full-history Gitleaks 8.30.1 scan: two rule matches identify the same historical `vercel.json` token at commit a9d60dd, line 10. No value is reproduced here. Owner rotation is unconfirmed, so there is no baseline exception and the full-history web scan remains failing. Removing it from history would not undo its exposure; history was not rewritten.
