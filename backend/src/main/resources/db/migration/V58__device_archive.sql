-- Device removal archives instead of deleting: ON DELETE CASCADE would destroy telemetry, alerts,
-- fuel readings, trips and scores. Archived rows keep history but leave every live scope.
ALTER TABLE devices
    ADD COLUMN archived_at timestamptz,
    ADD COLUMN archived_by uuid REFERENCES users(id) ON DELETE SET NULL;

-- Identifiers are unique among live devices only, so an archived IMEI/BLE MAC/fuel slot can be reused.
DO $$
DECLARE constraint_name text;
BEGIN
  FOR constraint_name IN
    SELECT c.conname FROM pg_constraint c
    WHERE c.conrelid='devices'::regclass AND c.contype='u'
      AND c.conkey=ARRAY[(SELECT attnum FROM pg_attribute WHERE attrelid='devices'::regclass AND attname='imei')]::smallint[]
  LOOP
    EXECUTE format('ALTER TABLE devices DROP CONSTRAINT %I',constraint_name);
  END LOOP;
END $$;
CREATE UNIQUE INDEX uq_devices_live_imei ON devices(imei) WHERE archived_at IS NULL;
-- Historical lookups by IMEI (including archived rows) keep an index.
CREATE INDEX idx_devices_imei_all ON devices(imei);

DROP INDEX IF EXISTS uq_devices_ble_mac_address;
CREATE UNIQUE INDEX uq_devices_ble_mac_address
    ON devices (upper(ble_mac_address)) WHERE ble_mac_address IS NOT NULL AND archived_at IS NULL;
DROP INDEX IF EXISTS uq_fuel_gateway_channel;
CREATE UNIQUE INDEX uq_fuel_gateway_channel
    ON devices (gateway_device_id, lower(fuel_sensor_channel)) WHERE fuel_sensor_channel IS NOT NULL AND archived_at IS NULL;
DROP INDEX IF EXISTS uq_fuel_gateway_lls_slot;
CREATE UNIQUE INDEX uq_fuel_gateway_lls_slot
    ON devices (gateway_device_id, fuel_lls_slot) WHERE fuel_lls_slot IS NOT NULL AND archived_at IS NULL;
