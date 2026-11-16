-- Vehicle journeys exist independently of an identified driver. No administrator is assumed to be a driver.
ALTER TABLE trips ALTER COLUMN driver_id DROP NOT NULL;
ALTER TABLE trips ADD COLUMN IF NOT EXISTS stationary_since timestamp;
CREATE INDEX IF NOT EXISTS idx_trip_stationary_cleanup ON trips(status,stationary_since,id);
-- Fail safely if old data has multiple open trips; reconcile that data before applying this index.
CREATE UNIQUE INDEX IF NOT EXISTS uq_trip_one_active_vehicle ON trips(device_id) WHERE status='IN_PROGRESS';
