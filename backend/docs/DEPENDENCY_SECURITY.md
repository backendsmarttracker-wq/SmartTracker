# Runtime dependency verification

Reviewed 15 November 2026. Package advisories and demonstrated application reachability are separate checks; neither is silently suppressed.

The primary backend now uses Spring Boot 4.0.9 and its managed Spring Framework 7 dependencies. The migration includes modular MVC, Flyway and cache starters, matching test modules, updated owner-provisioning auto-configuration imports and Testcontainers 2 imports. Framework 7 jars were not mixed into Boot 3.

The resolved runtime graph was scanned through the public OSV query-batch API: **181 dependencies, zero reported findings** at the time of this scan. This replaces the older 137-dependency scan and its two unresolved Spring MVC findings. It is a point-in-time advisory result, not proof of absence of vulnerabilities or a production acceptance certificate. Continue dependency and container scanning in CI.

The adopted graph passed a full isolated regression run before the subsequent dashboard entitlement changes. Desktop/phone, light/dark route checks also ran on this graph: 85 routes, 340 views, no recorded page errors, server failures or document overflow in fixtures. Consult the latest REMEDIATION-REPORT.md checkpoint for final test totals and remaining acceptance gates.

Jackson 2 remains explicitly selected for HTTP converters, codecs and STOMP to preserve the existing wire format. Boot 4 supports this compatibility path but deprecates it; a separately tested Jackson 3 migration remains technical debt. Do not remove those selections without HTTP, date/UUID, security-error and realtime serialization tests. [Boot JSON documentation](https://docs.spring.io/spring-boot/reference/features/json.html), [Boot 4 migration guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide).

Log4j API and its bridge remain aligned through the BOM override to 2.25.5. [Apache security advisory](https://logging.apache.org/security.html#CVE-2026-49844). The earlier Spring findings are documented by the [SSE advisory](https://spring.io/security/cve-2026-47890/) and [XSLT advisory](https://spring.io/security/cve-2026-47884/); static non-use of affected view features was never treated as a package fix.

The frontend has its own dependency inventory. Historical public map-token rotation, real provider configuration, PostgreSQL/PostGIS migrations and query plans, hardware and the new-server runtime remain separate acceptance work. No production deployment, PR or push was performed.
