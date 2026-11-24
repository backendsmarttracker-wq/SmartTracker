-- Typed tracker alarms decoded from the protocol (comma-separated alarm names, e.g. SOS or POWER_CUT) and the
-- tracker's own backup-battery state travel with each record so the alert worker can evaluate them.
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS alarm varchar(128);
ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS low_internal_battery boolean;
-- A record that arrives after a newer position still raises its alarm, but only alarm rules run for it.
ALTER TABLE telemetry_alert_jobs ADD COLUMN IF NOT EXISTS alarm_only boolean NOT NULL DEFAULT false;
