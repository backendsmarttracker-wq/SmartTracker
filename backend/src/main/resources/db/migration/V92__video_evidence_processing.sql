ALTER TABLE video_recorder_commands ADD COLUMN admission_until timestamp with time zone;
ALTER TABLE video_live_streams ADD COLUMN playback_resource_id uuid;
ALTER TABLE video_live_streams ADD COLUMN playback_start timestamp with time zone;
ALTER TABLE video_live_streams ADD COLUMN playback_end timestamp with time zone;
ALTER TABLE video_live_streams ADD COLUMN playback_storage integer;
ALTER TABLE video_live_streams ADD COLUMN playback_paused boolean NOT NULL DEFAULT false;

-- Intent is committed before downlink, so command_id deliberately precedes its command ledger row.
CREATE TABLE video_evidence_requests (
    id uuid PRIMARY KEY,
    event_id uuid NOT NULL REFERENCES dashcam_events(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    device_id uuid NOT NULL REFERENCES devices(id),
    credential_version bigint NOT NULL,
    command_id uuid NOT NULL UNIQUE,
    identifier_hex varchar(32) NOT NULL,
    expected_files integer NOT NULL CHECK(expected_files BETWEEN 1 AND 255),
    retention_class varchar(12) NOT NULL CHECK(retention_class IN ('ROUTINE','ALARM','CRITICAL')),
    captured_at timestamp with time zone,
    state varchar(16) NOT NULL DEFAULT 'WAITING' CHECK(state IN ('WAITING','RECEIVING','READY','PARTIAL','NO_MEDIA','CANCELLED','FAILED')),
    retry_stage integer NOT NULL DEFAULT 0 CHECK(retry_stage BETWEEN 0 AND 4),
    next_attempt_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deadline_at timestamp with time zone NOT NULL,
    lease_token uuid,
    lease_until timestamp with time zone,
    last_error varchar(160),
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(device_id,credential_version,identifier_hex),
    UNIQUE(event_id)
);
CREATE INDEX video_evidence_due_idx ON video_evidence_requests(next_attempt_at,lease_until) WHERE state IN ('WAITING','RECEIVING','PARTIAL','NO_MEDIA');

CREATE TABLE video_recording_resources (
    id uuid PRIMARY KEY,
    command_id uuid NOT NULL REFERENCES video_recorder_commands(id),
    resource_key varchar(64) NOT NULL,
    channel integer NOT NULL CHECK(channel BETWEEN 1 AND 32),
    start_at timestamp with time zone NOT NULL,
    end_at timestamp with time zone NOT NULL,
    alarm_flags varchar(16) NOT NULL,
    media_type integer NOT NULL CHECK(media_type BETWEEN 0 AND 3),
    stream_type integer NOT NULL CHECK(stream_type BETWEEN 0 AND 2),
    storage_type integer NOT NULL CHECK(storage_type BETWEEN 0 AND 2),
    size_bytes bigint NOT NULL CHECK(size_bytes BETWEEN 0 AND 4294967295),
    received_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK(end_at>=start_at),
    UNIQUE(command_id,resource_key)
);

ALTER TABLE video_media ADD COLUMN source_media_id uuid REFERENCES video_media(id);
ALTER TABLE video_media ADD COLUMN processing_state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(processing_state IN ('PENDING','PROCESSING','RETRY','READY','REVIEW'));
ALTER TABLE video_media ADD COLUMN process_attempts integer NOT NULL DEFAULT 0;
ALTER TABLE video_media ADD COLUMN next_process_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE video_media ADD COLUMN process_lease_token uuid;
ALTER TABLE video_media ADD COLUMN process_lease_until timestamp with time zone;
ALTER TABLE video_media ADD COLUMN process_error varchar(160);
ALTER TABLE video_media ADD COLUMN media_metadata text NOT NULL DEFAULT '{}';
CREATE TABLE video_processing_budget(id integer PRIMARY KEY CHECK(id=1));
INSERT INTO video_processing_budget(id) VALUES(1);
CREATE UNIQUE INDEX video_media_derivative_idx ON video_media(source_media_id,kind) WHERE source_media_id IS NOT NULL;
CREATE INDEX video_media_processing_idx ON video_media(processing_state,next_process_at,process_lease_until) WHERE source_media_id IS NULL AND deleted_at IS NULL;
