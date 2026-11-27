ALTER TABLE devices ADD COLUMN last_communication_at timestamp with time zone;
UPDATE devices d SET last_communication_at=s.received_at AT TIME ZONE 'UTC' FROM device_latest_state s WHERE s.device_id=d.id;
