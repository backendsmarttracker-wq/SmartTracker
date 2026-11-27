ALTER TABLE tracking_gateway_devices ADD COLUMN activated_at timestamp with time zone;
ALTER TABLE tracking_gateway_devices ADD COLUMN pending_native boolean NOT NULL DEFAULT false;
ALTER TABLE tracking_gateway_devices ADD COLUMN last_gateway_at timestamp with time zone;
ALTER TABLE telemetry_events ADD COLUMN position_key varchar(64);
