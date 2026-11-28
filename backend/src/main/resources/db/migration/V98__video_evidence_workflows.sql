CREATE TABLE video_event_annotations (
    id uuid PRIMARY KEY,
    event_id uuid NOT NULL REFERENCES dashcam_events(id),
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    actor_id uuid NOT NULL REFERENCES users(id),
    request_hash varchar(64) NOT NULL,
    body varchar(2000) NOT NULL,
    tags text NOT NULL DEFAULT '[]',
    false_positive boolean,
    review_reason varchar(500),
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX video_annotations_event_idx ON video_event_annotations(event_id,created_at,id);
CREATE TABLE video_event_reviews (
    event_id uuid PRIMARY KEY REFERENCES dashcam_events(id),
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    false_positive boolean NOT NULL,
    reason varchar(500) NOT NULL,
    reviewed_by uuid NOT NULL REFERENCES users(id),
    reviewed_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE video_evidence_shares (
    id uuid PRIMARY KEY,
    media_id uuid NOT NULL REFERENCES video_media(id),
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    ownership_boundary timestamp with time zone,
    actor_id uuid NOT NULL REFERENCES users(id),
    actor_token_version bigint NOT NULL,
    token_hash varchar(64) NOT NULL UNIQUE,
    title varchar(120) NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    revoked_by uuid REFERENCES users(id),
    access_count bigint NOT NULL DEFAULT 0,
    last_accessed_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX video_shares_media_idx ON video_evidence_shares(media_id,created_at,id);
CREATE TABLE video_casepacks (
    id uuid PRIMARY KEY,
    event_id uuid NOT NULL REFERENCES dashcam_events(id),
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    ownership_boundary timestamp with time zone,
    actor_id uuid NOT NULL REFERENCES users(id),
    actor_token_version bigint NOT NULL,
    state varchar(16) NOT NULL CHECK(state IN ('BUILDING','READY','DOWNLOADING','DOWNLOADED','FAILED','EXPIRED')),
    file_count integer NOT NULL DEFAULT 0,
    size_bytes bigint NOT NULL DEFAULT 0,
    sha256 varchar(64),
    expires_at timestamp with time zone NOT NULL,
    lease_until timestamp with time zone,
    error varchar(120),
    local_cleanup_pending boolean NOT NULL DEFAULT true,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX video_casepacks_expiry_idx ON video_casepacks(state,expires_at,lease_until);
CREATE TABLE video_casepack_budget(id integer PRIMARY KEY CHECK(id=1));
INSERT INTO video_casepack_budget(id) VALUES(1);
CREATE TABLE video_casepack_files (
    pack_id uuid NOT NULL REFERENCES video_casepacks(id),
    media_id uuid NOT NULL REFERENCES video_media(id),
    sha256 varchar(64) NOT NULL,
    size_bytes bigint NOT NULL,
    PRIMARY KEY(pack_id,media_id)
);
CREATE TABLE video_coaching_tasks (
    id uuid PRIMARY KEY,
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    event_id uuid REFERENCES dashcam_events(id),
    driver_id uuid NOT NULL REFERENCES users(id),
    driver_name varchar(200) NOT NULL,
    assigned_by uuid NOT NULL REFERENCES users(id),
    title varchar(200) NOT NULL,
    notes varchar(2000),
    status varchar(16) NOT NULL DEFAULT 'OPEN' CHECK(status IN ('OPEN','COMPLETED')),
    due_at timestamp with time zone,
    completed_by uuid REFERENCES users(id),
    completed_at timestamp with time zone,
    completion_note varchar(500),
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX video_coaching_device_idx ON video_coaching_tasks(device_id,organisation_id,created_at,id);
