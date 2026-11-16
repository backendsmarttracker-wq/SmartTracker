-- telemetry_events -> monthly range partitions (D3). CUTOVER WINDOW ONLY; rehearse first (README.md).
--
-- Why not a Flyway migration: converting a populated table cannot be done online in place.
-- PostgreSQL requires every unique constraint on a partitioned table to include the partition key,
-- so PRIMARY KEY(id) becomes (id, event_time) and UNIQUE(device_id, ingest_key) becomes
-- (device_id, ingest_key, event_time). Foreign keys that reference telemetry_events(id)
-- (V54 telemetry_alert_jobs) cannot target a partitioned table without the key column.
-- Both are semantic changes that need an owner decision and code review before production.
--
-- Run as the migration owner with ingest stopped (API and gateway down), inside one transaction:
--   psql -U smarttracker_migrator -d smarttracker -v ON_ERROR_STOP=1 \
--        -v confirm_cutover=1 -v months_back=24 -v months_ahead=3 -f telemetry-partition-cutover.sql
\set ON_ERROR_STOP on
\if :{?confirm_cutover}
\else
\echo 'Refused: pass -v confirm_cutover=1 during an announced maintenance window'
\quit 3
\endif

\if :{?months_back}
\else
\set months_back 24
\endif
\if :{?months_ahead}
\else
\set months_ahead 3
\endif

BEGIN;
-- psql does not interpolate inside dollar-quoted blocks; pass the window through settings.
SELECT set_config('cutover.months_back', :'months_back', true), set_config('cutover.months_ahead', :'months_ahead', true);
SET LOCAL lock_timeout = '10s';
SET LOCAL statement_timeout = 0;

DO $$
BEGIN
    IF current_user <> 'smarttracker_migrator' OR current_database() <> 'smarttracker' THEN
        RAISE EXCEPTION 'run as smarttracker_migrator on smarttracker';
    END IF;
    IF EXISTS (SELECT 1 FROM pg_partitioned_table WHERE partrelid = 'public.telemetry_events'::regclass) THEN
        RAISE EXCEPTION 'telemetry_events is already partitioned';
    END IF;
    -- Refuse while anything still references telemetry_events; those constraints need a reviewed plan.
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE contype = 'f' AND confrelid = 'public.telemetry_events'::regclass) THEN
        RAISE EXCEPTION 'foreign keys reference telemetry_events (%): drop/redesign them in a reviewed step first',
            (SELECT string_agg(conrelid::regclass || '.' || conname, ', ') FROM pg_constraint
              WHERE contype = 'f' AND confrelid = 'public.telemetry_events'::regclass);
    END IF;
END $$;

LOCK TABLE telemetry_events IN ACCESS EXCLUSIVE MODE;

-- New parent with identical columns, defaults, NOT NULLs and check constraints.
CREATE TABLE telemetry_events_partitioned (LIKE telemetry_events INCLUDING DEFAULTS INCLUDING CONSTRAINTS INCLUDING GENERATED)
    PARTITION BY RANGE (event_time);
ALTER TABLE telemetry_events_partitioned ADD PRIMARY KEY (id, event_time);
CREATE UNIQUE INDEX uq_telemetry_device_ingest_p ON telemetry_events_partitioned (device_id, ingest_key, event_time);
ALTER TABLE telemetry_events_partitioned ADD FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE CASCADE;

-- Monthly partitions covering existing data plus the requested future months, and a default catch-all.
DO $$
DECLARE
    first_month date := date_trunc('month', COALESCE((SELECT min(event_time) FROM telemetry_events), now()))::date;
    last_month  date := (date_trunc('month', now()) + make_interval(months => current_setting('cutover.months_ahead')::int))::date;
    m date;
BEGIN
    first_month := GREATEST(first_month, (date_trunc('month', now()) - make_interval(months => current_setting('cutover.months_back')::int))::date);
    m := first_month;
    WHILE m <= last_month LOOP
        EXECUTE format('CREATE TABLE %I PARTITION OF telemetry_events_partitioned FOR VALUES FROM (%L) TO (%L)',
                       'telemetry_events_' || to_char(m, 'YYYY_MM'), m, (m + interval '1 month')::date);
        m := (m + interval '1 month')::date;
    END LOOP;
    EXECUTE 'CREATE TABLE telemetry_events_default PARTITION OF telemetry_events_partitioned DEFAULT';
END $$;

INSERT INTO telemetry_events_partitioned SELECT * FROM telemetry_events;

-- Recreate secondary indexes on the parent (propagated to partitions).
CREATE INDEX ON telemetry_events_partitioned (device_id, event_time DESC, received_at DESC, id DESC);
CREATE INDEX ON telemetry_events_partitioned (device_id, received_at DESC, id DESC);
CREATE INDEX ON telemetry_events_partitioned (device_id, event_time DESC, received_at DESC, id DESC)
    WHERE latitude IS NOT NULL AND longitude IS NOT NULL;
CREATE INDEX ON telemetry_events_partitioned (alert_status, alert_next_attempt, received_at, id);
CREATE INDEX ON telemetry_events_partitioned USING gist (geom);
CREATE INDEX ON telemetry_events_partitioned USING brin (event_time);

-- Swap names; keep the old table for verification and rollback until explicitly dropped.
ALTER TABLE telemetry_events RENAME TO telemetry_events_unpartitioned;
ALTER TABLE telemetry_events_partitioned RENAME TO telemetry_events;

-- Geometry sync trigger from V13 must exist on the new parent.
DROP TRIGGER IF EXISTS trg_telemetry_events_sync_geom ON telemetry_events_unpartitioned;
CREATE TRIGGER trg_telemetry_events_sync_geom BEFORE INSERT OR UPDATE OF latitude, longitude
    ON telemetry_events FOR EACH ROW EXECUTE FUNCTION trackpro_sync_point_geom();

DO $$
BEGIN
    IF (SELECT count(*) FROM telemetry_events) <> (SELECT count(*) FROM telemetry_events_unpartitioned) THEN
        RAISE EXCEPTION 'row count mismatch after copy; rolling back';
    END IF;
END $$;
COMMIT;
\echo 'Cutover committed. Re-run 02-application-grants.sql, verify, then drop telemetry_events_unpartitioned in a later reviewed step.'
