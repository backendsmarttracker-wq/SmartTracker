CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_fuel_sensor_latest_seek
ON fuel_readings(device_id,event_time DESC,received_at DESC,id DESC);
