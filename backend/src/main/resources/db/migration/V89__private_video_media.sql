CREATE TABLE video_media (
    id uuid PRIMARY KEY,
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    device_id uuid NOT NULL REFERENCES devices(id),
    event_id uuid REFERENCES dashcam_events(id),
    alarm_id uuid REFERENCES device_alerts(id),
    kind varchar(20) NOT NULL CHECK(kind IN ('ORIGINAL','PLAYABLE','PREVIEW_480','PREVIEW_960','PREVIEW_1920','PHOTO')),
    object_key varchar(512) NOT NULL UNIQUE,
    content_type varchar(100) NOT NULL,
    size_bytes bigint NOT NULL CHECK(size_bytes>=0),
    sha256 varchar(64),
    captured_at timestamp with time zone,
    received_at timestamp with time zone NOT NULL,
    retention_class varchar(12) NOT NULL CHECK(retention_class IN ('ROUTINE','ALARM','CRITICAL')),
    expires_at timestamp with time zone NOT NULL,
    legal_hold boolean NOT NULL DEFAULT false,
    deleted_at timestamp with time zone,
    delete_attempts integer NOT NULL DEFAULT 0,
    last_delete_error varchar(160),
    next_delete_at timestamp with time zone,
    upload_state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(upload_state IN ('PENDING','UPLOADING','RETRY','STORED','DELETING','DELETED')),
    upload_attempts integer NOT NULL DEFAULT 0,
    next_upload_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_upload_error varchar(160),
    lease_token uuid,
    lease_until timestamp with time zone,
    local_cleanup_pending boolean NOT NULL DEFAULT true,
    original_name varchar(200),
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX video_media_device_time_idx ON video_media(device_id,received_at DESC,id);
CREATE INDEX video_media_upload_idx ON video_media(upload_state,next_upload_at,lease_until);
CREATE INDEX video_media_expiry_idx ON video_media(expires_at,id) WHERE deleted_at IS NULL AND legal_hold=false;
CREATE INDEX video_media_local_cleanup_idx ON video_media(id) WHERE local_cleanup_pending=true;
