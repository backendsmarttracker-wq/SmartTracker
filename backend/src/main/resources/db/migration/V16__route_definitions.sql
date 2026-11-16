CREATE TABLE IF NOT EXISTS route_definitions (
    id UUID PRIMARY KEY,
    organisation_id UUID REFERENCES organisations(id) ON DELETE CASCADE,
    created_by UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id UUID REFERENCES devices(id) ON DELETE SET NULL,
    name VARCHAR(120) NOT NULL,
    description TEXT,
    start_name VARCHAR(160),
    end_name VARCHAR(160),
    start_lat DOUBLE PRECISION NOT NULL,
    start_lng DOUBLE PRECISION NOT NULL,
    end_lat DOUBLE PRECISION NOT NULL,
    end_lng DOUBLE PRECISION NOT NULL,
    geometry_json TEXT NOT NULL,
    geom geometry(LineString, 4326) NOT NULL,
    distance_m DOUBLE PRECISION NOT NULL DEFAULT 0,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_route_definitions_org ON route_definitions(organisation_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_route_definitions_creator ON route_definitions(created_by, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_route_definitions_device ON route_definitions(device_id);
CREATE INDEX IF NOT EXISTS idx_route_definitions_geom ON route_definitions USING gist(geom);

CREATE OR REPLACE FUNCTION trackpro_sync_route_definition_geom()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    NEW.geom := ST_Force2D(ST_SetSRID(ST_GeomFromGeoJSON(NEW.geometry_json), 4326))::geometry(LineString, 4326);
    NEW.distance_m := ST_Length(NEW.geom::geography);
    NEW.updated_at := CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_route_definitions_sync_geom ON route_definitions;
CREATE TRIGGER trg_route_definitions_sync_geom
BEFORE INSERT OR UPDATE OF geometry_json ON route_definitions
FOR EACH ROW EXECUTE FUNCTION trackpro_sync_route_definition_geom();

COMMENT ON TABLE route_definitions IS 'Reusable planned fleet routes drawn by users.';
COMMENT ON COLUMN route_definitions.geom IS 'PostGIS LineString for route display and spatial compliance checks.';
