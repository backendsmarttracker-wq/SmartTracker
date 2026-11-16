-- Fuel samples published over MQTT carry a device-time fingerprint so QoS 1 redelivery is idempotent.
-- Legacy rows keep a NULL key; PostgreSQL unique indexes allow any number of NULLs.
ALTER TABLE fuel_readings ADD COLUMN IF NOT EXISTS ingest_key varchar(64);
CREATE UNIQUE INDEX IF NOT EXISTS uq_fuel_device_ingest ON fuel_readings(device_id,ingest_key);

-- Records rejected from an otherwise acknowledged tracker packet. One row per tracker and reason keeps storage bounded.
CREATE TABLE IF NOT EXISTS telemetry_rejections (
    device_id uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    reason varchar(64) NOT NULL,
    rejected_count bigint NOT NULL CHECK(rejected_count>0),
    first_rejected_at timestamp NOT NULL,
    last_rejected_at timestamp NOT NULL,
    last_event_time timestamp,
    PRIMARY KEY(device_id,reason)
);
