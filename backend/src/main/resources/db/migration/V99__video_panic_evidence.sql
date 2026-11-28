ALTER TABLE video_recording_requests ADD COLUMN IF NOT EXISTS event_id uuid REFERENCES dashcam_events(id);
ALTER TABLE video_recording_requests ADD COLUMN IF NOT EXISTS retention_class varchar(12);
ALTER TABLE video_recording_requests ADD COLUMN IF NOT EXISTS captured_at timestamp with time zone;
CREATE TABLE video_panic_evidence (
 id uuid PRIMARY KEY,event_id uuid NOT NULL REFERENCES dashcam_events(id),device_id uuid NOT NULL REFERENCES devices(id),
 organisation_id uuid NOT NULL REFERENCES organisations(id),credential_version bigint NOT NULL,ownership_boundary timestamp with time zone,
 channel integer NOT NULL CHECK(channel BETWEEN 1 AND 32),captured_at timestamp with time zone NOT NULL,
 start_at timestamp with time zone NOT NULL,end_at timestamp with time zone NOT NULL,deadline_at timestamp with time zone NOT NULL,
 state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','RECEIVING','READY','REVIEW','NO_MEDIA','CANCELLED')),
 attempts integer NOT NULL DEFAULT 0,next_attempt_at timestamp with time zone NOT NULL,
 lease_token uuid,lease_until timestamp with time zone,last_error varchar(160),created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(event_id,channel)
);
CREATE INDEX video_panic_due_idx ON video_panic_evidence(state,next_attempt_at,lease_until);
CREATE INDEX video_panic_device_idx ON video_panic_evidence(device_id,created_at);
CREATE TABLE video_panic_attempts (
 intent_id uuid NOT NULL REFERENCES video_panic_evidence(id),attempt integer NOT NULL CHECK(attempt BETWEEN 1 AND 3),
 request_id uuid NOT NULL UNIQUE,created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(intent_id,attempt)
);
