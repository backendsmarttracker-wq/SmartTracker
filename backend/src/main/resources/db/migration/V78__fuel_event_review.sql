CREATE TABLE fuel_detections (
    id uuid PRIMARY KEY,
    device_id uuid NOT NULL REFERENCES devices(id),
    organisation_id uuid NOT NULL REFERENCES organisations(id),
    reading_id uuid NOT NULL UNIQUE REFERENCES fuel_readings(id),
    event_time timestamp with time zone NOT NULL,
    last_sample_at timestamp with time zone NOT NULL,
    stable_since timestamp with time zone NOT NULL,
    before_liters double precision NOT NULL,
    after_liters double precision NOT NULL,
    volume_liters double precision NOT NULL,
    detected_liters double precision NOT NULL,
    event_type varchar(12) NOT NULL,
    status varchar(12) NOT NULL,
    evidence_count integer NOT NULL DEFAULT 1,
    coverage_gap boolean NOT NULL DEFAULT false,
    stationary boolean NOT NULL DEFAULT false,
    driving_samples integer NOT NULL DEFAULT 0,
    reason varchar(240) NOT NULL,
    reviewed_by uuid,
    reviewed_at timestamp with time zone
);
CREATE INDEX fuel_detections_scope_time_idx ON fuel_detections(organisation_id,event_time DESC,id);
CREATE INDEX fuel_detections_sensor_status_idx ON fuel_detections(device_id,status,last_sample_at);
CREATE TABLE fuel_event_reviews (
    id uuid PRIMARY KEY,
    event_id uuid NOT NULL REFERENCES fuel_detections(id),
    actor_id uuid NOT NULL,
    previous_status varchar(12) NOT NULL,
    new_status varchar(12) NOT NULL,
    reason varchar(500) NOT NULL,
    reviewed_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
