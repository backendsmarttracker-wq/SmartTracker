# Smart Tracker backend

Spring Boot 4.0.9 / Java 17 API, tracking ingestion, background processing and tenant-scoped fleet services. PostgreSQL/PostGIS is the deployment database; Redis supports caching and coordination.

The production scope and acceptance work are tracked in REMEDIATION-PLAN.md and REMEDIATION-REPORT.md. A successful embedded-fixture run is not PostgreSQL, hardware or production acceptance.

## Local tests

Tests require `TRACKPRO_TEST_JWT_SECRET`: a fresh Base64-encoded 32-byte random value. Set it in the current process without printing it. Do not use a production signing key.

PowerShell:

```powershell
$testSigningMaterial = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Fill($testSigningMaterial)
$env:TRACKPRO_TEST_JWT_SECRET = [Convert]::ToBase64String($testSigningMaterial)
$env:SMARTTRACKER_TESTCONTAINERS = 'false'
$env:SMARTTRACKER_SECURITY_TEST_JDBC_URL = ''
.\mvnw.cmd test
```

This runs embedded disposable fixtures. The database acceptance tests are deliberately skipped without a CI database; report those skips explicitly. The owner has chosen not to set up a local database server.

CI enables the disposable PostgreSQL/PostGIS checks and runs `python3 scripts/verify-database-test-evidence.py`. That gate rejects missing, failed or skipped database checks. Real CI results are required before database acceptance can be claimed.

## Build

```powershell
.\mvnw.cmd package
```

H2 is a test dependency and is excluded from the default production artifact. Runtime JSON compatibility currently uses Jackson 2 explicitly; HTTP converter selection is covered by a regression check. Migrations and their Flyway companion configuration files must be committed with the tests that verify them.

## Isolated application preview

The `local-preview` Spring profile is for disposable sample-data review. It requires explicit preview credentials and test-classpath access to H2:

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local-preview" "-Dspring-boot.run.useTestClasspath=true"
```

Supply fresh preview credentials privately as described in docs/SECURE_CONFIGURATION.md. Do not copy deployment settings into a preview. Preview data and credentials are not production accounts.

## Deployment configuration

Provide the database connection, database-role credentials, signing material, allowed origins and configured provider credentials explicitly. There is no documented default login or fallback secret. The protected owner is created by private one-time provisioning, not by an application restart.

See docs/SECURE_CONFIGURATION.md, docs/ACCOUNT_AND_LICENCE_ARCHITECTURE.md and deploy/security/ for the configuration and role boundaries. Generate deployment secrets freshly in the approved new environment.

Build deployment images in CI. The new server pulls reviewed images and runs migrations as the migration role; it does not compile application source while serving traffic. Server access and publishing are restricted to the owner-provided infrastructure and repositories.
