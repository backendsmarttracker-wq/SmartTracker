ALTER TABLE video_recorders ADD COLUMN protocol_profile varchar(20) NOT NULL DEFAULT 'STANDARD';
ALTER TABLE video_recorders ADD COLUMN device_timezone varchar(64);
ALTER TABLE video_recorders ADD COLUMN clock_offset_ms bigint;
ALTER TABLE video_recorders ADD COLUMN clock_confirmed_at timestamp with time zone;
CREATE TABLE video_event_details (
    event_id uuid PRIMARY KEY REFERENCES dashcam_events(id),
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    handling_state varchar(16) NOT NULL DEFAULT 'NEW' CHECK(handling_state IN ('NEW','ACKNOWLEDGED','RESOLVED')),
    handled_by uuid REFERENCES users(id),
    handled_at timestamp with time zone,
    handling_note varchar(500),
    address varchar(1000),
    address_attempts integer NOT NULL DEFAULT 0,
    next_address_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    raw_time timestamp with time zone,
    clock_state varchar(20) NOT NULL DEFAULT 'UNKNOWN',
    corroboration varchar(24) NOT NULL DEFAULT 'NOT_CHECKED',
    corroboration_reason varchar(500),
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX video_events_handling_idx ON video_event_details(organisation_id,handling_state,created_at);
CREATE TABLE video_notice_preferences (
    user_id uuid PRIMARY KEY REFERENCES users(id),
    notice boolean NOT NULL DEFAULT true,
    sound boolean NOT NULL DEFAULT false,
    updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO alert_rules(id,organisation_id,name,type,enabled,conditions,vehicle_ids,notify_web,notify_email,emails,cooldown_minutes,created_at,updated_at)
SELECT gen_random_uuid(),o.id,t.name,t.type,t.enabled,t.conditions::jsonb,'[]'::jsonb,true,false,'[]'::jsonb,10,now(),now()
FROM organisations o CROSS JOIN (VALUES
 ('Forward collision', 'VIDEO_FORWARD_COLLISION', true, '{}'),('Lane departure', 'VIDEO_LANE_DEPARTURE', true, '{}'),
 ('Tailgating', 'VIDEO_TAILGATING', true, '{}'),('Pedestrian collision', 'VIDEO_PEDESTRIAN_COLLISION', true, '{}'),
 ('Driver fatigue', 'VIDEO_DRIVER_FATIGUE', true, '{}'),('Driver distraction', 'VIDEO_DRIVER_DISTRACTION', true, '{}'),
 ('Phone use', 'VIDEO_PHONE_USE', true, '{}'),('Smoking', 'VIDEO_SMOKING', true, '{}'),('Seatbelt', 'VIDEO_SEATBELT', true, '{}'),
 ('Camera obstruction', 'VIDEO_CAMERA_OBSTRUCTION', true, '{}'),('Signal loss', 'VIDEO_SIGNAL_LOSS', true, '{}'),
 ('Storage failure', 'VIDEO_STORAGE_FAILURE', true, '{}')
) AS t(name,type,enabled,conditions)
WHERE EXISTS(SELECT 1 FROM alert_rules r WHERE r.organisation_id=o.id AND r.type='DASHCAM_ALERT' AND r.enabled=true)
AND NOT EXISTS(SELECT 1 FROM alert_rules r WHERE r.organisation_id=o.id AND r.type=t.type);
