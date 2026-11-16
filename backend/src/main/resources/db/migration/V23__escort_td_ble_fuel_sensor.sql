ALTER TABLE devices ADD COLUMN IF NOT EXISTS ble_mac_address VARCHAR(17);
ALTER TABLE devices ADD COLUMN IF NOT EXISTS gateway_device_id UUID REFERENCES devices(id) ON DELETE SET NULL;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS fuel_measurement_range INTEGER;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS tank_capacity_liters DOUBLE PRECISION;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS fuel_calibration_json TEXT;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS sensor_battery_low_mv INTEGER DEFAULT 3200;

CREATE UNIQUE INDEX IF NOT EXISTS uq_devices_ble_mac_address
    ON devices (upper(ble_mac_address)) WHERE ble_mac_address IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_devices_gateway_device_id ON devices(gateway_device_id);

ALTER TABLE fuel_readings ADD COLUMN IF NOT EXISTS raw_level INTEGER;
ALTER TABLE fuel_readings ADD COLUMN IF NOT EXISTS sensor_battery_mv INTEGER;
ALTER TABLE fuel_readings ADD COLUMN IF NOT EXISTS sensor_mac VARCHAR(17);
