ALTER TABLE devices ADD COLUMN fuel_configuration_at timestamp with time zone;
ALTER TABLE fuel_reconcile_jobs ADD COLUMN last_error varchar(160);
