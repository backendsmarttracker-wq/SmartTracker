-- Indexed top-one seeks used by latest telemetry and live tracking.
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_telemetry_device_received_id
    ON telemetry_events (device_id, received_at DESC, id DESC);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_telemetry_device_position_received_id
    ON telemetry_events (device_id, received_at DESC, id DESC)
    WHERE latitude IS NOT NULL AND longitude IS NOT NULL;
