-- Newest report per device, maintained by ingestion in the same transaction (DeviceLatestStateStore).
-- Fleet-wide reads use it instead of searching telemetry history per device.
CREATE TABLE device_latest_state (
    device_id   uuid PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
    event_id    uuid NOT NULL,
    event_time  timestamp NOT NULL,
    received_at timestamp NOT NULL,
    latitude    double precision,
    longitude   double precision,
    speed_kph   double precision,
    heading_deg double precision,
    satellites  integer,
    ignition    boolean,
    voltage_mv  integer,
    gps_fix     boolean
);

-- Backfill from existing history with the same ordering readers used (event_time, received_at, id).
INSERT INTO device_latest_state(device_id,event_id,event_time,received_at,latitude,longitude,speed_kph,heading_deg,satellites,ignition,voltage_mv,gps_fix)
SELECT DISTINCT ON (t.device_id) t.device_id,t.id,t.event_time,t.received_at,t.latitude,t.longitude,t.speed_kph,t.heading_deg,t.satellites,t.ignition,t.voltage_mv,t.gps_fix
FROM telemetry_events t
ORDER BY t.device_id,t.event_time DESC,t.received_at DESC,t.id DESC;
