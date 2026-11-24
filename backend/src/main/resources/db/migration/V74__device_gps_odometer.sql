-- Trackers without a hardware odometer (most GT06 units) get a GPS-derived odometer so dashboard mileage can be
-- calibrated for every vehicle. odometer_source becomes HARDWARE once the tracker reports its own odometer.
ALTER TABLE devices ADD COLUMN IF NOT EXISTS odometer_source varchar(8);
ALTER TABLE devices ADD COLUMN IF NOT EXISTS gps_odometer_m bigint;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS gps_odometer_lat double precision;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS gps_odometer_lon double precision;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS gps_odometer_at timestamptz;
