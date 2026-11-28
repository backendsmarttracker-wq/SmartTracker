CREATE TABLE video_native_event_receipts (
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    credential_version bigint NOT NULL,
    event_key varchar(64) NOT NULL,
    event_id uuid NOT NULL REFERENCES dashcam_events(id),
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(device_id,organisation_id,credential_version,event_key)
);
CREATE INDEX video_native_event_receipt_idx ON video_native_event_receipts(event_id);
