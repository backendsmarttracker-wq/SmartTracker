-- New/disposable PostgreSQL cluster only. Run as its bootstrap administrator using psql.
-- No passwords in arguments, variables, scripts or source control. Set them with \password interactively.
\set ON_ERROR_STOP on
\if :{?smarttracker_new_cluster}
\else
\echo 'Refused: explicitly identify a new/disposable cluster with -v smarttracker_new_cluster=1'
\quit 3
\endif
\if :smarttracker_new_cluster
\else
\echo 'Refused: the new/disposable cluster confirmation must be true'
\quit 3
\endif

DO $$
BEGIN
    IF current_database() <> 'postgres' THEN RAISE EXCEPTION 'Connect to the new cluster postgres maintenance database'; END IF;
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname='smarttracker_migrator') THEN CREATE ROLE smarttracker_migrator LOGIN; END IF;
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname='smarttracker_app') THEN CREATE ROLE smarttracker_app LOGIN; END IF;
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname='smarttracker_reporting') THEN CREATE ROLE smarttracker_reporting LOGIN; END IF;
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname='smarttracker_traccar') THEN CREATE ROLE smarttracker_traccar LOGIN; END IF;
    IF EXISTS (
        SELECT FROM pg_auth_members m JOIN pg_roles r ON r.oid=m.member
        WHERE r.rolname IN ('smarttracker_migrator','smarttracker_app','smarttracker_reporting','smarttracker_traccar')
    ) THEN RAISE EXCEPTION 'Review unexpected existing role memberships before continuing'; END IF;
END $$;

ALTER ROLE smarttracker_migrator NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT;
ALTER ROLE smarttracker_app NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT;
ALTER ROLE smarttracker_reporting NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT;
ALTER ROLE smarttracker_traccar NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT;

SELECT 'CREATE DATABASE smarttracker OWNER smarttracker_migrator' WHERE NOT EXISTS(SELECT FROM pg_database WHERE datname='smarttracker')
\gexec
SELECT 'CREATE DATABASE smarttracker_traccar OWNER smarttracker_traccar' WHERE NOT EXISTS(SELECT FROM pg_database WHERE datname='smarttracker_traccar')
\gexec

DO $$ BEGIN
    IF EXISTS(SELECT FROM pg_database WHERE datname='smarttracker' AND pg_get_userbyid(datdba)<>'smarttracker_migrator')
       OR EXISTS(SELECT FROM pg_database WHERE datname='smarttracker_traccar' AND pg_get_userbyid(datdba)<>'smarttracker_traccar') THEN
       RAISE EXCEPTION 'Existing database ownership differs; stop and review this cluster';
    END IF;
END $$;

REVOKE ALL ON DATABASE smarttracker FROM PUBLIC;
REVOKE ALL ON DATABASE smarttracker_traccar FROM PUBLIC;
GRANT CONNECT ON DATABASE smarttracker TO smarttracker_migrator,smarttracker_app,smarttracker_reporting;
GRANT CONNECT ON DATABASE smarttracker_traccar TO smarttracker_traccar;

\connect smarttracker
CREATE EXTENSION IF NOT EXISTS postgis;
REVOKE INSERT,UPDATE,DELETE ON public.spatial_ref_sys FROM smarttracker_app;
GRANT SELECT ON public.spatial_ref_sys TO smarttracker_app;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
ALTER SCHEMA public OWNER TO smarttracker_migrator;
GRANT USAGE ON SCHEMA public TO smarttracker_app;
-- Future tables: no DELETE by default (D6). 02-application-grants.sql grants DELETE only on the
-- reviewed list of tables the code deletes from. The REVOKE corrects clusters bootstrapped earlier.
ALTER DEFAULT PRIVILEGES FOR ROLE smarttracker_migrator IN SCHEMA public
    REVOKE DELETE ON TABLES FROM smarttracker_app;
ALTER DEFAULT PRIVILEGES FOR ROLE smarttracker_migrator IN SCHEMA public
    GRANT SELECT,INSERT,UPDATE ON TABLES TO smarttracker_app;
ALTER DEFAULT PRIVILEGES FOR ROLE smarttracker_migrator IN SCHEMA public
    GRANT USAGE,SELECT ON SEQUENCES TO smarttracker_app;

\connect smarttracker_traccar
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
ALTER SCHEMA public OWNER TO smarttracker_traccar;

\connect postgres
ALTER ROLE smarttracker_app SET statement_timeout='15s';
ALTER ROLE smarttracker_app SET idle_in_transaction_session_timeout='15s';
ALTER ROLE smarttracker_reporting SET default_transaction_read_only=on;
ALTER ROLE smarttracker_reporting SET statement_timeout='30s';
ALTER ROLE smarttracker_reporting SET idle_in_transaction_session_timeout='15s';
\echo 'Roles prepared without passwords. Set fresh passwords using interactive psql \password for each LOGIN role.'
