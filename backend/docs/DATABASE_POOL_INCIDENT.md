# Database connection exhaustion (9 November 2026)

A subsequent database activity snapshot shows 30 active telemetry SELECT sessions in transactions roughly 39–47 minutes old. The SELECT text was truncated, so exact attribution still needs the full query. The deployed source has correlated MAX(received_at) latest-per-device queries; those have been replaced with indexed top-one seeks.

The supplied production log shows `HikariPool-1 - Connection is not available, request timed out after 5000ms`, followed by `CannotCreateTransactionException`, in both HTTP requests and tracker ingestion. This confirms connection acquisition failure, but does not distinguish held connections, blocked queries, or inability to establish replacements. The configured source connection timeout and the deployed five-second timeout also differ; inspect the deployed configuration when comparing results.

## Query and index correction

Latest telemetry uses one bounded, timeout-protected lookup per distinct device. Position lookups exclude status-only readings; ties resolve by ID. V29 adds received-time and valid-position indexes concurrently, outside a Flyway transaction. The backend repository also carries the pending additive V27/V28 migrations to keep migration order aligned before V29.

A disposable local PostgreSQL database with 100,000 synthetic rows successfully applied both concurrent indexes. EXPLAIN ANALYZE selected the intended indexes for both top-one queries (one index search each). This validates the SQL shape, not performance on the live database.

## Additional connection protection

Telemetry, fuel and alert MQTT publications are queued only after the database transaction commits, and run on a separate bounded worker. Rollbacks emit no MQTT notifications. Broker acknowledgements have a two-second wait limit. A full queue logs a skipped live notification rather than performing network I/O in the submitting transaction. Stored records remain authoritative; this is a best-effort live notification queue, not a durable outbox. Database connection failures return HTTP 503 with a generic retryable message and retain the server-side exception log.

These changes address a blocking network-I/O path found during investigation. They are not proof that MQTT caused the production incident. The new live activity snapshot points to active database reads rather than proving a broker wait. The full SELECT and its plan are still needed to confirm the deployed query. Redis and other external calls still require separate investigation if the incident persists.

## Read-only live inspection

On the VPS, capture database activity before restarting the backend:

```sh
docker exec trackpro-postgres sh -lc 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT pid, state, wait_event_type, wait_event, now()-xact_start AS transaction_age, left(query,160) AS query FROM pg_stat_activity WHERE datname=current_database() ORDER BY xact_start NULLS LAST;"'
```

If threads must be inspected and the running Java image lacks `jcmd`, `docker kill --signal=QUIT trackpro-backend` requests the JVM's thread dump in `docker logs`; it is a JVM diagnostic signal rather than container termination for the standard HotSpot JVM. Review the running image and PID before using that diagnostic. Do not terminate database sessions without identifying their work.

## Verification

Unit checks cover commit-only publication, rollback suppression, independent publishing threads, submitting-thread responsiveness while a broker blocks, and the database-unavailable response. Existing fleet alert and fuel persistence tests verify ingestion behavior. The full auth integration test requires its H2 test schema settings rather than PostgreSQL-only Flyway migrations. No production recovery is claimed until the changed backend is deployed and live endpoints are checked.

## V29 startup follow-up

The production startup log reached V29 and remained there. The patch initially omitted `spring.flyway.postgresql.transactional-lock: false`. Flyway requires session-level locking for concurrent indexes in addition to the migration's `executeInTransaction=false`. This setting is now bound through Spring Boot's Flyway properties.

A local smoke test loaded the actual YAML, applied V29 through Flyway 9.22.3 to 100,000 synthetic PostgreSQL rows, validated migration history and checked that both indexes were valid. This ran on local PostgreSQL 18.3 (Flyway warned that its tested support extends to PostgreSQL 15); the live server is PostgreSQL 15.8. Recovery cleanup was separately tested against an intentionally failed concurrent index build: only the invalid named index was removed and the valid index remained. The script now waits for container health before reporting success. Live recovery still requires operator execution and endpoint checks.
