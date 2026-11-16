# Telemetry partition cutover (D3)

`telemetry-partition-cutover.sql` converts `telemetry_events` into monthly range partitions on
`event_time`. It is **not** a Flyway migration because the conversion is not safe online:

- unique constraints on a partitioned table must include the partition key, so `PRIMARY KEY(id)` becomes
  `(id, event_time)` and the idempotency key `UNIQUE(device_id, ingest_key)` becomes
  `(device_id, ingest_key, event_time)`;
- foreign keys referencing `telemetry_events(id)` (V54 `telemetry_alert_jobs`, ON DELETE CASCADE) cannot
  reference a partitioned table on `id` alone. The script refuses while any such foreign key exists.

Until an owner-approved redesign of those two points exists, production uses the V60 BRIN index on
`event_time` plus the bounded `TelemetryRetentionJob` (enable with `TELEMETRY_RETENTION_ENABLED=true`).

## Rehearsal (mandatory before any production window)

1. Restore the newest production dump into a scratch database on a staging host
   (`deploy/backup/restore-drill.sh` shows the restore commands; do not drop the scratch database).
2. Apply the reviewed foreign-key/idempotency redesign to the scratch database.
3. Time the script: `time psql -U smarttracker_migrator -d <scratch> -v confirm_cutover=1 -f telemetry-partition-cutover.sql`
   (edit the database check in the script for the scratch name only on the staging copy).
4. Re-run `backend/deploy/security/02-application-grants.sql`; run the backend PostGIS test suite and an
   API smoke test (latest position, history range, alert jobs) against the scratch database.
5. Record duration, row counts, disk peak (the copy roughly doubles table size) and any errors.

## Production window

1. Announce downtime longer than the rehearsed duration; confirm a verified backup from the same night.
2. Stop ingest: `docker compose stop backend traccar` (devices buffer and reconnect).
3. Run the script as `smarttracker_migrator` with `-v confirm_cutover=1`.
4. Re-apply `02-application-grants.sql`, start services with `deploy.sh --status` checks, verify.
5. Drop `telemetry_events_unpartitioned` only in a later reviewed step after a further backup.

Rollback before step 5: in one transaction, rename `telemetry_events` to `telemetry_events_partitioned_failed`
and `telemetry_events_unpartitioned` back to `telemetry_events`, recreate the V13 trigger on it, and
re-apply grants. Rows ingested after the cutover must be copied back first.
