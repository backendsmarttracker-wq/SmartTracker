CREATE TABLE video_operations_budget(id integer PRIMARY KEY CHECK(id=1));
INSERT INTO video_operations_budget(id) VALUES(1);
CREATE TABLE video_health_checks (
    check_key varchar(50) PRIMARY KEY,
    state varchar(16) NOT NULL CHECK(state IN ('HEALTHY','FAILED')),
    detail varchar(120) NOT NULL,
    email_eligible boolean NOT NULL DEFAULT true,
    consecutive_failures integer NOT NULL DEFAULT 0,
    incident_id uuid,
    first_failed_at timestamp with time zone,
    notice_queued_at timestamp with time zone,
    checked_at timestamp with time zone NOT NULL
);
CREATE TABLE video_health_deliveries (
    id uuid PRIMARY KEY,
    check_key varchar(50) NOT NULL REFERENCES video_health_checks(check_key),
    incident_id uuid NOT NULL,
    recipient varchar(320) NOT NULL,
    status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','RUNNING','RETRY','ACCEPTED','FAILED','SKIPPED')),
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    lease_token uuid,
    lease_until timestamp with time zone,
    provider_id varchar(160),
    last_error varchar(120),
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(check_key,incident_id,recipient)
);
CREATE INDEX video_health_delivery_due_idx ON video_health_deliveries(status,next_attempt_at,lease_until);
CREATE TABLE video_recovery_issues (
    media_id uuid PRIMARY KEY,
    device_id uuid NOT NULL,
    source_media_id uuid,
    reason varchar(120) NOT NULL,
    first_noticed_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_noticed_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at timestamp with time zone
);
CREATE TABLE video_retention_sweeps (
    id integer PRIMARY KEY CHECK(id=1),
    run_for date,
    started_at timestamp with time zone,
    completed_at timestamp with time zone,
    next_batch_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    lease_token uuid,
    lease_until timestamp with time zone
);
INSERT INTO video_retention_sweeps(id) VALUES(1);
