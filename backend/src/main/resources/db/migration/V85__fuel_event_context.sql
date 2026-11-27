ALTER TABLE fuel_detections ADD COLUMN baseline_at timestamp with time zone;
ALTER TABLE fuel_detections ADD COLUMN latitude double precision;
ALTER TABLE fuel_detections ADD COLUMN longitude double precision;
ALTER TABLE fuel_detections ADD COLUMN location_time timestamp with time zone;
ALTER TABLE fuel_detections ADD COLUMN trusted_zone varchar(200);
ALTER TABLE devices ADD COLUMN fuel_subtract_drains boolean NOT NULL DEFAULT true;
ALTER TABLE devices ADD COLUMN fuel_trusted_zones text;
