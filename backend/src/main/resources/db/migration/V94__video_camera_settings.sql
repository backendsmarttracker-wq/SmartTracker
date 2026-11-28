CREATE TABLE video_camera_channels (
 device_id uuid NOT NULL REFERENCES devices(id),organisation_id uuid NOT NULL REFERENCES organisations(id),
 channel integer NOT NULL CHECK(channel BETWEEN 1 AND 32),label varchar(80) NOT NULL,
 position varchar(16) NOT NULL CHECK(position IN ('ROAD','CABIN','REAR','SIDE','OTHER')),
 enabled boolean NOT NULL DEFAULT true,updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(device_id,channel)
);
ALTER TABLE video_live_streams ADD COLUMN playback_finished boolean NOT NULL DEFAULT false;
ALTER TABLE video_live_streams ADD COLUMN playback_played_ms bigint NOT NULL DEFAULT 0;
ALTER TABLE video_live_streams ADD COLUMN playback_remaining_ms bigint;
CREATE TABLE video_parameter_values (
 device_id uuid NOT NULL REFERENCES devices(id),organisation_id uuid NOT NULL REFERENCES organisations(id),
 credential_version bigint NOT NULL,parameter_id bigint NOT NULL,value_hex varchar(510) NOT NULL,
 read_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,PRIMARY KEY(device_id,parameter_id)
);
CREATE TABLE video_usage_policies (
 device_id uuid PRIMARY KEY REFERENCES devices(id),organisation_id uuid NOT NULL REFERENCES organisations(id),
 monthly_bytes bigint CHECK(monthly_bytes>0),warn_percent integer NOT NULL DEFAULT 80 CHECK(warn_percent BETWEEN 1 AND 100),
 updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
