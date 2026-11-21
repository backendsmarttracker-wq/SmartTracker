# Web dependency security verification

21 November 2026 release: CI blocked the web image because the Debian 13 distroless
runtime included libssl3t64 3.5.7 with CVE-2026-124709. Debian 13 has no packaged fix
yet; Debian 12's OpenSSL 3.0 is not affected (see
[Debian's tracker](https://security-tracker.debian.org/tracker/CVE-2026-124709)).
The web build uses official Node 24 Bookworm slim. The final runtime uses Ubuntu
24.04 (the same OS family as the API) with ca-certificates and libstdc++6, OS security
updates, and only the upstream Node binary copied from the build image. The full
Node image also included vulnerable unused OS tools and npm/yarn dependencies;
those build-time toolchains are not part of the application runtime. Numeric UID/GID
65532, the standalone build and direct Node entrypoint remain. Build-time checks
exercise Node 24 and crypto. This runtime includes package-management/shell tools
and is larger than distroless; CI must scan the entire result and smoke-test the
unprivileged login route before publishing or deployment. No CVE is ignored and scan
severity is unchanged.

The image preserves `/nodejs/bin/node` for the production Compose health check,
in addition to its normal Node entrypoint. CI exercises that executable against the
running unprivileged login route; a successful image startup alone is insufficient.

13 November 2026: Next.js and its matching ESLint configuration were upgraded from 16.2.3 to 16.4.6 and pinned. Compatible transitive fixes were applied without forced major updates or install scripts. The initial production audit reported one critical, four high and one moderate package finding; the follow-up `npm audit --omit=dev` reports zero findings. The complete development audit still reports seven moderate findings in the TypeScript ESLint/minimatch chain; these are not claimed resolved.

17 Node regression tests pass. Production type generation, TypeScript and the patched production build pass. A browser check on the patched build with a loopback mock backend verified fresh CSP nonces, storage cleanup, normal/filename-route CSRF, host-only Secure/HttpOnly cookies, forged admin denial and user/admin refresh revocation, with no page/CSP errors. The final React compatibility changes are included in the subsequent build; a repeat browser run is pending.

The upgraded ESLint rules exposed existing effect/ref/purity diagnostics. Render-time map ref writes, AI retry display state, analytics snapshot timing, playback attempt keys and state declaration order were corrected. The new set-state-in-effect diagnostic stays visible as a warning for an explicit list of existing mount/scope-fetch components; other files retain its strict default. Lint currently reports zero errors and 36 warnings. This is a documented compatibility baseline, not a claim that those fetch-effect patterns were refactored or all warnings resolved.

Windows retained an old loaded compiler DLL in an npm temporary directory during the successful upgrade. It was not manually deleted or renamed. The installed Next.js package and production build report 16.4.6. Runtime/provider/real-account and deployment verification remain open.
