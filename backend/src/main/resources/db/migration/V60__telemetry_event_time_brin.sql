-- D3: compact capture-time index for retention and time-range scans on the append-mostly telemetry table.
-- Built concurrently (non-transactional, see the .conf companion) so ingest is not blocked.
-- If a concurrent build is interrupted, PostgreSQL leaves an INVALID index; drop it and rerun the release.
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_telemetry_event_time_brin
    ON telemetry_events USING brin (event_time) WITH (pages_per_range = 32);
