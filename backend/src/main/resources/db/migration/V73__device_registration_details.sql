ALTER TABLE devices ADD COLUMN IF NOT EXISTS registration_details jsonb;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS odometer_calibration_pending boolean NOT NULL DEFAULT false;
