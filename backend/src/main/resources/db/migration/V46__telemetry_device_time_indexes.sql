-- Device time identifies the newest observation; receipt time and ID break ties deterministically.
CREATE INDEX IF NOT EXISTS idx_telemetry_device_time_received ON telemetry_events(device_id,event_time DESC,received_at DESC,id DESC);
CREATE INDEX IF NOT EXISTS idx_telemetry_device_position_time ON telemetry_events(device_id,event_time DESC,received_at DESC,id DESC)
    WHERE latitude IS NOT NULL AND longitude IS NOT NULL;
