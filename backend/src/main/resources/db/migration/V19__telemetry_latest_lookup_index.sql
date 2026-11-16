CREATE INDEX IF NOT EXISTS idx_telemetry_device_received
    ON telemetry_events(device_id, received_at DESC);
