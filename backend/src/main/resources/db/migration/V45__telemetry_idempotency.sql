-- Legacy samples remain unchanged. Fingerprints apply only to newly received timestamped observations.
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS ingest_key varchar(64);
CREATE UNIQUE INDEX IF NOT EXISTS uq_telemetry_device_ingest ON telemetry_events(device_id,ingest_key);
