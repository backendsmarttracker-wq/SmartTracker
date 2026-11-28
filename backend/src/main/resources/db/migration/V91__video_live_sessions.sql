CREATE TABLE video_live_budget(id integer PRIMARY KEY CHECK(id=1));
INSERT INTO video_live_budget(id) VALUES(1);
CREATE TABLE video_live_streams (
    id uuid PRIMARY KEY,
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    credential_version bigint NOT NULL,
    channel integer NOT NULL CHECK(channel BETWEEN 1 AND 32),
    quality varchar(2) NOT NULL CHECK(quality IN ('SD','HD')),
    state varchar(20) NOT NULL CHECK(state IN ('QUEUED','STARTING','PLAYING','RECOVERING','FAILED','STOPPED')),
    attempts integer NOT NULL DEFAULT 0,
    last_start_at timestamp with time zone,
    last_frame_at timestamp with time zone,
    received_bytes bigint NOT NULL DEFAULT 0,
    error varchar(200),
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ended_at timestamp with time zone
);
CREATE UNIQUE INDEX video_live_stream_active_idx ON video_live_streams(device_id,channel) WHERE ended_at IS NULL;
CREATE INDEX video_live_stream_org_idx ON video_live_streams(organisation_id,ended_at);
CREATE TABLE video_live_viewers (
    id uuid PRIMARY KEY,
    stream_id uuid NOT NULL REFERENCES video_live_streams(id),
    actor_id uuid NOT NULL REFERENCES users(id),
    expires_at timestamp with time zone NOT NULL,
    closed_at timestamp with time zone,
    whep_resource varchar(200),
    hls_session uuid,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX video_live_viewer_expiry_idx ON video_live_viewers(stream_id,closed_at,expires_at);
