-- Run as postgres, connected to smarttracker_traccar. Set a private password with
-- psql's \password smarttracker_gateway_reader after running this script.
\set ON_ERROR_STOP on
DO $$ BEGIN
    IF current_database()<>'smarttracker_traccar' THEN RAISE EXCEPTION 'Wrong gateway database'; END IF;
    IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname='smarttracker_gateway_reader') THEN
        CREATE ROLE smarttracker_gateway_reader LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
    END IF;
END $$;
ALTER ROLE smarttracker_gateway_reader SET default_transaction_read_only=on;
ALTER ROLE smarttracker_gateway_reader SET statement_timeout='5s';
GRANT CONNECT ON DATABASE smarttracker_traccar TO smarttracker_gateway_reader;
GRANT USAGE ON SCHEMA public TO smarttracker_gateway_reader;
GRANT SELECT ON tc_devices,tc_positions TO smarttracker_gateway_reader;
-- Arrival inventory is a deliberate versioned schema adapter, independent of fix-time API filtering.
CREATE INDEX CONCURRENTLY IF NOT EXISTS tc_positions_device_arrival_idx ON tc_positions(deviceid,id);
