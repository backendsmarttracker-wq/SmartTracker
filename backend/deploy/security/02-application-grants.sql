-- Run after migrations, connected to the new/disposable smarttracker database as its migration owner.
\set ON_ERROR_STOP on
DO $$ BEGIN
    IF current_database()<>'smarttracker' OR current_user<>'smarttracker_migrator' THEN
        RAISE EXCEPTION 'Expected the smarttracker migration owner on its own new database';
    END IF;
END $$;

-- Extension-owned objects are deliberately excluded; the bootstrap administrator grants their reads.
SELECT format('GRANT SELECT,INSERT,UPDATE,DELETE ON TABLE %I.%I TO smarttracker_app',n.nspname,c.relname)
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relkind IN ('r','p','v') AND c.relowner=(SELECT oid FROM pg_roles WHERE rolname=current_user)
\gexec
SELECT format('GRANT USAGE,SELECT ON SEQUENCE %I.%I TO smarttracker_app',n.nspname,c.relname)
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relkind='S' AND c.relowner=(SELECT oid FROM pg_roles WHERE rolname=current_user)
\gexec
REVOKE ALL ON flyway_schema_history FROM smarttracker_app;
REVOKE UPDATE,DELETE ON security_audit_events FROM smarttracker_app;
GRANT SELECT,INSERT ON security_audit_events TO smarttracker_app;
REVOKE ALL ON device_quarantine_gate FROM smarttracker_app;
-- SELECT permits locking the existing gate; UPDATE is required for SELECT FOR UPDATE.
GRANT SELECT,UPDATE ON device_quarantine_gate TO smarttracker_app;

-- Reporting receives curated operational projections, never authentication or provider secrets.
CREATE SCHEMA IF NOT EXISTS reporting AUTHORIZATION smarttracker_migrator;
REVOKE ALL ON SCHEMA reporting FROM PUBLIC;
GRANT USAGE ON SCHEMA reporting TO smarttracker_reporting;
-- Archived devices (V58) stay visible for trusted historical reporting; archived_at distinguishes them.
-- The column is appended last so CREATE OR REPLACE VIEW remains valid on an existing view.
CREATE OR REPLACE VIEW reporting.devices AS
    SELECT id,organisation_id,name,vehicle_plate,device_type,status,archived_at FROM public.devices;
CREATE OR REPLACE VIEW reporting.telemetry AS
    SELECT id,device_id,event_time,received_at,latitude,longitude,speed_kph,ignition FROM public.telemetry_events;
CREATE OR REPLACE VIEW reporting.fuel AS
    SELECT id,device_id,event_time,fuel_level_pct,fuel_liters,temperature_c FROM public.fuel_readings;
GRANT SELECT ON ALL TABLES IN SCHEMA reporting TO smarttracker_reporting;
REVOKE ALL ON SCHEMA public FROM smarttracker_reporting;
SELECT format('REVOKE ALL ON TABLE %I.%I FROM smarttracker_reporting',n.nspname,c.relname)
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relkind IN ('r','p','v') AND c.relowner=(SELECT oid FROM pg_roles WHERE rolname=current_user)
\gexec
