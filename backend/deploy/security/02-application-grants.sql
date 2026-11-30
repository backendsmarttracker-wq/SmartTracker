-- Run after migrations, connected to the new/disposable smarttracker database as its migration owner.
\set ON_ERROR_STOP on
DO $$ BEGIN
    IF current_database()<>'smarttracker' OR current_user<>'smarttracker_migrator' THEN
        RAISE EXCEPTION 'Expected the smarttracker migration owner on its own new database';
    END IF;
END $$;

-- One transaction: DELETE is revoked and re-granted together, so a rerun never opens a window
-- in which the running API loses a privilege it needs.
BEGIN;

-- Extension-owned objects are deliberately excluded; the bootstrap administrator grants their reads.
-- DELETE is not granted by default (D6). Audit, ledger and history tables stay delete-protected.
SELECT format('GRANT SELECT,INSERT,UPDATE ON TABLE %I.%I TO smarttracker_app',n.nspname,c.relname)
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relkind IN ('r','p','v') AND c.relowner=(SELECT oid FROM pg_roles WHERE rolname=current_user)
\gexec
SELECT format('REVOKE DELETE ON TABLE %I.%I FROM smarttracker_app',n.nspname,c.relname)
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relkind IN ('r','p','v') AND c.relowner=(SELECT oid FROM pg_roles WHERE rolname=current_user)
\gexec
-- Tables the API code actually deletes from (verified 16 Nov 2026 by searching repositories, JPA
-- delete()/deleteBy*/deleteAll calls, @ManyToMany/@ElementCollection join tables and JDBC DELETE).
-- Rows removed by ON DELETE CASCADE/SET NULL foreign keys need no grant: PostgreSQL runs referential
-- actions as the table owner. Adding a code path that deletes from another table requires a reviewed
-- addition here; see docs/DATABASE_ROLES.md.
SELECT format('GRANT DELETE ON TABLE public.%I TO smarttracker_app',t)
FROM unnest(ARRAY[
    'alert_rule_state',                     -- AlertRuleStateStore, DeviceDataTransfer (JDBC)
    'telemetry_events',                     -- TelemetryRetentionJob bounded retention (D3)
    'telemetry_alert_jobs',                 -- TelemetryAlertJobs removes finished jobs (V54)
    'device_user_assignments',              -- user assignment join table (devices are archived, never deleted: V58)
    'users','user_roles',                   -- AdminUserService/AccountUserService delete + join table
    'organisations',                        -- AccountDirectoryService delete (empty accounts only)
    'platform_admin_grants',                -- PlatformGrantService deleteByUserId
    'alert_notification_setting_vehicles',  -- @ElementCollection replacement on save
    'fleet_records',                        -- FleetRecord/Operations/AdminAccess controllers
    'maintenance_records','expenses','documents','vendors','consigners','elock_devices','tyre_records',
    'geofences','route_definitions',
    -- Video configuration rows replaced on save (JDBC delete-then-insert): VideoRecorderSettings
    -- (channels, usage policy, parameter values) and VideoVendorService (external device binding).
    'video_camera_channels','video_usage_policies','video_parameter_values','video_vendor_devices',
    -- Secondary account links removed from a vehicle (DeviceAccountLinkService.unlink, primary transfer).
    'device_account_links'
]) AS t
WHERE to_regclass('public.'||quote_ident(t)) IS NOT NULL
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

COMMIT;
