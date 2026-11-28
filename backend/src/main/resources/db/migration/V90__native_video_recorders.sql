CREATE TABLE video_recorders (
    device_id uuid PRIMARY KEY REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    terminal_id varchar(20) NOT NULL UNIQUE,
    auth_code_encrypted text NOT NULL,
    credential_version bigint NOT NULL DEFAULT 1,
    ownership_boundary timestamp with time zone,
    enrolment_until timestamp with time zone NOT NULL,
    next_sequence integer NOT NULL DEFAULT 0 CHECK(next_sequence BETWEEN 0 AND 32767),
    max_video_channels integer CHECK(max_video_channels BETWEEN 1 AND 32),
    capabilities text,
    last_seen_at timestamp with time zone,
    capabilities_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE video_recorder_commands (
    id uuid PRIMARY KEY,
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    actor_id uuid REFERENCES users(id),
    credential_version bigint NOT NULL,
    sequence integer NOT NULL CHECK(sequence BETWEEN 1 AND 32767),
    message_id integer NOT NULL,
    command varchar(40) NOT NULL,
    request_hash varchar(64) NOT NULL,
    arguments text NOT NULL DEFAULT '{}',
    status varchar(20) NOT NULL CHECK(status IN ('SENT','ACCEPTED','COMPLETED','REJECTED','FAILED','TIMED_OUT','UNCONFIRMED')),
    response text,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX video_recorder_commands_history_idx ON video_recorder_commands(device_id,created_at DESC,id);
CREATE INDEX video_recorder_commands_pending_idx ON video_recorder_commands(device_id,sequence,message_id) WHERE status IN ('SENT','ACCEPTED');
CREATE TABLE video_recording_requests (
    id uuid PRIMARY KEY,
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    credential_version bigint NOT NULL,
    command_id uuid REFERENCES video_recorder_commands(id),
    password_hash varchar(64) NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    max_bytes bigint NOT NULL CHECK(max_bytes BETWEEN 1 AND 1073741824),
    received_bytes bigint NOT NULL DEFAULT 0 CHECK(received_bytes>=0),
    received_files integer NOT NULL DEFAULT 0,
    active_upload uuid,
    lease_until timestamp with time zone,
    status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','RECEIVING','PAUSED','COMPLETED','CANCELLED','EXPIRED','FAILED')),
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX video_recording_requests_expiry_idx ON video_recording_requests(status,expires_at);
CREATE TABLE video_recording_files (
    request_id uuid NOT NULL REFERENCES video_recording_requests(id),
    name varchar(100) NOT NULL,
    media_id uuid NOT NULL UNIQUE,
    size_bytes bigint,
    sha256 varchar(64),
    state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','RECEIVING','RECEIVED')),
    PRIMARY KEY(request_id,name)
);
CREATE TABLE video_attachment_admissions (
    command_id uuid PRIMARY KEY REFERENCES video_recorder_commands(id),
    manifest text NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE video_attachment_files (
    command_id uuid NOT NULL REFERENCES video_attachment_admissions(command_id),
    name varchar(100) NOT NULL,
    media_id uuid NOT NULL UNIQUE,
    size_bytes bigint NOT NULL CHECK(size_bytes BETWEEN 1 AND 104857600),
    file_type integer CHECK(file_type BETWEEN 0 AND 4),
    state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','RECEIVING','RECEIVED')),
    lease_token uuid,
    lease_until timestamp with time zone,
    PRIMARY KEY(command_id,name)
);
