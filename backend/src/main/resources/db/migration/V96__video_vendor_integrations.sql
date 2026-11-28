CREATE TABLE video_vendor_connections (
 id uuid PRIMARY KEY,organisation_id uuid NOT NULL REFERENCES organisations(id),vendor varchar(24) NOT NULL,
 label varchar(80) NOT NULL,enabled boolean NOT NULL DEFAULT true,config_version bigint NOT NULL DEFAULT 1,
 base_url varchar(512),events_path varchar(256),media_hosts text NOT NULL DEFAULT '[]',
 credentials_encrypted text,webhook_secret_encrypted text NOT NULL,
 sync_enabled boolean NOT NULL DEFAULT false,sync_requested boolean NOT NULL DEFAULT false,next_sync_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,sync_cursor varchar(2000),sync_from timestamp with time zone,
 sync_to timestamp with time zone,completed_to timestamp with time zone,sync_lease uuid,sync_lease_until timestamp with time zone,
 last_sync_at timestamp with time zone,last_error varchar(160),created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX video_vendor_connections_org_idx ON video_vendor_connections(organisation_id,id);
CREATE TABLE video_vendor_devices (
 connection_id uuid NOT NULL REFERENCES video_vendor_connections(id),external_device_id varchar(128) NOT NULL,
 device_id uuid NOT NULL REFERENCES devices(id),organisation_id uuid NOT NULL REFERENCES organisations(id),
 ownership_boundary timestamp with time zone,PRIMARY KEY(connection_id,external_device_id)
);
CREATE TABLE video_vendor_events (
 connection_id uuid NOT NULL REFERENCES video_vendor_connections(id),external_event_id varchar(200) NOT NULL,
 event_id uuid NOT NULL UNIQUE REFERENCES dashcam_events(id),payload_hash varchar(64) NOT NULL,
 created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,PRIMARY KEY(connection_id,external_event_id)
);
CREATE TABLE video_vendor_media (
 id uuid PRIMARY KEY,event_id uuid NOT NULL REFERENCES dashcam_events(id),connection_id uuid NOT NULL REFERENCES video_vendor_connections(id),
 device_id uuid NOT NULL REFERENCES devices(id),organisation_id uuid NOT NULL REFERENCES organisations(id),ownership_boundary timestamp with time zone,
 media_id uuid NOT NULL UNIQUE,media_kind varchar(8) NOT NULL CHECK(media_kind IN ('CLIP','PHOTO')),
 source_url_encrypted text NOT NULL,source_identity varchar(64) NOT NULL,expected_sha256 varchar(64),
 captured_at timestamp with time zone NOT NULL,retention_class varchar(12) NOT NULL,
 state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','RETRY','RECEIVING','STORED','NO_MEDIA','CANCELLED')),
 attempts integer NOT NULL DEFAULT 0,next_attempt_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
 deadline_at timestamp with time zone NOT NULL,lease_token uuid,lease_until timestamp with time zone,last_error varchar(160),
 created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,UNIQUE(event_id,media_kind)
);
CREATE INDEX video_vendor_media_due_idx ON video_vendor_media(state,next_attempt_at,lease_until);
CREATE INDEX video_vendor_media_event_idx ON video_vendor_media(event_id,state);
ALTER TABLE video_event_details ADD COLUMN corroboration_attempts integer NOT NULL DEFAULT 0;
ALTER TABLE video_event_details ADD COLUMN next_corroboration_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP;
