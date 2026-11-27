ALTER TABLE trips ADD COLUMN last_moving_at timestamp with time zone;
CREATE TABLE trip_reconcile_jobs (
    device_id uuid PRIMARY KEY REFERENCES devices(id),
    from_time timestamp with time zone NOT NULL,
    cursor_time timestamp with time zone,
    cursor_id uuid,
    state_json text,
    completed boolean NOT NULL DEFAULT false,
    last_attempt_at timestamp with time zone,
    last_error varchar(160)
);
CREATE INDEX trip_reconcile_ready_idx ON trip_reconcile_jobs(completed,last_attempt_at);
