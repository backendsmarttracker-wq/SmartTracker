CREATE UNIQUE INDEX CONCURRENTLY telemetry_position_key_idx ON telemetry_events(device_id,position_key) WHERE position_key IS NOT NULL;
