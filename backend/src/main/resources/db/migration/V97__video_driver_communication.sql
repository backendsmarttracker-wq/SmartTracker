CREATE TABLE video_cabin_policies (
 organisation_id uuid PRIMARY KEY REFERENCES organisations(id),enabled boolean NOT NULL DEFAULT false,
 max_seconds integer NOT NULL DEFAULT 300 CHECK(max_seconds BETWEEN 1 AND 900),updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE video_cabin_sessions (
 id uuid PRIMARY KEY,device_id uuid NOT NULL REFERENCES devices(id),organisation_id uuid NOT NULL REFERENCES organisations(id),
 actor_id uuid NOT NULL REFERENCES users(id),credential_version bigint NOT NULL,channel integer NOT NULL CHECK(channel BETWEEN 1 AND 32),
 mode varchar(8) NOT NULL CHECK(mode IN ('LISTEN','TALK')),state varchar(16) NOT NULL DEFAULT 'CONNECTING' CHECK(state IN ('CONNECTING','LISTENING','ENDED','FAILED')),
 started_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,expires_at timestamp with time zone NOT NULL,ended_at timestamp with time zone,
 start_attempts integer NOT NULL DEFAULT 0,last_start_at timestamp with time zone,last_audio_at timestamp with time zone,
 stop_pending boolean NOT NULL DEFAULT false,stop_attempts integer NOT NULL DEFAULT 0,stop_command_id uuid,last_stop_at timestamp with time zone,
 reason varchar(100),received_bytes bigint NOT NULL DEFAULT 0,talk_bytes bigint NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX video_cabin_channel_idx ON video_cabin_sessions(device_id,channel) WHERE ended_at IS NULL;
CREATE INDEX video_cabin_expiry_idx ON video_cabin_sessions(expires_at,stop_pending);
CREATE TABLE video_stream_stop_requests (
 stream_id uuid PRIMARY KEY REFERENCES video_live_streams(id),device_id uuid NOT NULL REFERENCES devices(id),
 organisation_id uuid NOT NULL REFERENCES organisations(id),credential_version bigint NOT NULL,channel integer NOT NULL,
 playback boolean NOT NULL,state varchar(16) NOT NULL DEFAULT 'WAITING' CHECK(state IN ('WAITING','ACKNOWLEDGED','CANCELLED','FAILED')),
 command_id uuid,attempts integer NOT NULL DEFAULT 0,next_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
 lease_until timestamp with time zone,created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,last_error varchar(160)
);
CREATE INDEX video_stop_due_idx ON video_stream_stop_requests(state,next_at);
