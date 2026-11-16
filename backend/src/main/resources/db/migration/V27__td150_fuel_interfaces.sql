ALTER TABLE devices ADD COLUMN IF NOT EXISTS fuel_sensor_interface VARCHAR(16);
ALTER TABLE devices ADD COLUMN IF NOT EXISTS fuel_sensor_channel VARCHAR(32);
ALTER TABLE devices ADD COLUMN IF NOT EXISTS fuel_analog_min_v DOUBLE PRECISION;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS fuel_analog_max_v DOUBLE PRECISION;
CREATE UNIQUE INDEX IF NOT EXISTS uq_fuel_gateway_channel ON devices (gateway_device_id, lower(fuel_sensor_channel)) WHERE fuel_sensor_channel IS NOT NULL;
ALTER TABLE fuel_readings ADD COLUMN IF NOT EXISTS frequency_hz DOUBLE PRECISION;
ALTER TABLE fuel_readings ADD COLUMN IF NOT EXISTS analog_voltage DOUBLE PRECISION;
ALTER TABLE fuel_readings ADD COLUMN IF NOT EXISTS connection_fault BOOLEAN;

ALTER TABLE devices ADD COLUMN IF NOT EXISTS fuel_lls_slot INTEGER;
CREATE UNIQUE INDEX IF NOT EXISTS uq_fuel_gateway_lls_slot ON devices (gateway_device_id, fuel_lls_slot) WHERE fuel_lls_slot IS NOT NULL;
