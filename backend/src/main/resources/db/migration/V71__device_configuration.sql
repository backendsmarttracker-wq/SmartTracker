ALTER TABLE devices ADD COLUMN IF NOT EXISTS protocol varchar(24);
ALTER TABLE devices ADD COLUMN IF NOT EXISTS odometer_offset_m bigint;
