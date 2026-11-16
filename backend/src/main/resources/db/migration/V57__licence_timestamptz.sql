-- Licence instants were written from java.time.Instant through JDBC Timestamp values into
-- timestamp-without-time-zone columns. The service JVM ran in UTC, so the stored wall-clock values
-- are UTC; reinterpret them as UTC instants. After this migration an expiry cannot move by an
-- hour with the JVM/session zone or across a daylight-saving transition.
-- Each ALTER rewrites its table under an ACCESS EXCLUSIVE lock; licence tables are small
-- (one row per issued seat), so this runs inside the normal release window.
ALTER TABLE licence_packs
    ALTER COLUMN created_at TYPE timestamptz USING created_at AT TIME ZONE 'UTC';
ALTER TABLE licence_slots
    ALTER COLUMN expires_at TYPE timestamptz USING expires_at AT TIME ZONE 'UTC',
    ALTER COLUMN assigned_at TYPE timestamptz USING assigned_at AT TIME ZONE 'UTC',
    ALTER COLUMN auto_renew_attempted_at TYPE timestamptz USING auto_renew_attempted_at AT TIME ZONE 'UTC';
ALTER TABLE licence_policies
    ALTER COLUMN updated_at TYPE timestamptz USING updated_at AT TIME ZONE 'UTC';
ALTER TABLE licence_operations
    ALTER COLUMN created_at TYPE timestamptz USING created_at AT TIME ZONE 'UTC';
