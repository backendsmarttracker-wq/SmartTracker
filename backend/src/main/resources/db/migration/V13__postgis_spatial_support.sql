CREATE EXTENSION IF NOT EXISTS postgis;

ALTER TABLE telemetry_events ADD COLUMN IF NOT EXISTS geom geometry(Point, 4326);
ALTER TABLE locations ADD COLUMN IF NOT EXISTS geom geometry(Point, 4326);
ALTER TABLE device_alerts ADD COLUMN IF NOT EXISTS geom geometry(Point, 4326);
ALTER TABLE dashcam_events ADD COLUMN IF NOT EXISTS geom geometry(Point, 4326);
ALTER TABLE geofences ADD COLUMN IF NOT EXISTS geom geometry(Geometry, 4326);
ALTER TABLE geofences ADD COLUMN IF NOT EXISTS bbox geometry(Polygon, 4326);
ALTER TABLE trips ADD COLUMN IF NOT EXISTS route_geom geometry(LineString, 4326);
ALTER TABLE trips ADD COLUMN IF NOT EXISTS route_distance_m DOUBLE PRECISION;

CREATE OR REPLACE FUNCTION trackpro_point_from_lng_lat(lng DOUBLE PRECISION, lat DOUBLE PRECISION)
RETURNS geometry
LANGUAGE sql
IMMUTABLE
AS $$
    SELECT CASE
        WHEN lng IS NULL OR lat IS NULL THEN NULL
        WHEN lng < -180 OR lng > 180 OR lat < -90 OR lat > 90 THEN NULL
        ELSE ST_SetSRID(ST_MakePoint(lng, lat), 4326)
    END
$$;

CREATE OR REPLACE FUNCTION trackpro_sync_point_geom()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    NEW.geom := trackpro_point_from_lng_lat(NEW.longitude, NEW.latitude);
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_telemetry_events_sync_geom ON telemetry_events;
CREATE TRIGGER trg_telemetry_events_sync_geom
BEFORE INSERT OR UPDATE OF latitude, longitude ON telemetry_events
FOR EACH ROW EXECUTE FUNCTION trackpro_sync_point_geom();

DROP TRIGGER IF EXISTS trg_locations_sync_geom ON locations;
CREATE TRIGGER trg_locations_sync_geom
BEFORE INSERT OR UPDATE OF latitude, longitude ON locations
FOR EACH ROW EXECUTE FUNCTION trackpro_sync_point_geom();

DROP TRIGGER IF EXISTS trg_device_alerts_sync_geom ON device_alerts;
CREATE TRIGGER trg_device_alerts_sync_geom
BEFORE INSERT OR UPDATE OF latitude, longitude ON device_alerts
FOR EACH ROW EXECUTE FUNCTION trackpro_sync_point_geom();

DROP TRIGGER IF EXISTS trg_dashcam_events_sync_geom ON dashcam_events;
CREATE TRIGGER trg_dashcam_events_sync_geom
BEFORE INSERT OR UPDATE OF latitude, longitude ON dashcam_events
FOR EACH ROW EXECUTE FUNCTION trackpro_sync_point_geom();

CREATE OR REPLACE FUNCTION trackpro_geofence_geom(
    geofence_type VARCHAR,
    geometry_json TEXT,
    center_lng DOUBLE PRECISION,
    center_lat DOUBLE PRECISION,
    radius_m DOUBLE PRECISION
)
RETURNS geometry
LANGUAGE plpgsql
AS $$
DECLARE
    point_geom geometry;
    parsed_geom geometry;
BEGIN
    IF upper(coalesce(geofence_type, '')) = 'CIRCLE'
       AND center_lng IS NOT NULL
       AND center_lat IS NOT NULL
       AND radius_m IS NOT NULL
       AND radius_m > 0 THEN
        point_geom := trackpro_point_from_lng_lat(center_lng, center_lat);
        IF point_geom IS NULL THEN
            RETURN NULL;
        END IF;
        RETURN ST_Transform(ST_Buffer(ST_Transform(point_geom, 3857), radius_m), 4326);
    END IF;

    IF geometry_json IS NULL OR btrim(geometry_json) = '' THEN
        RETURN NULL;
    END IF;

    BEGIN
        parsed_geom := ST_SetSRID(ST_GeomFromGeoJSON(geometry_json), 4326);
        IF GeometryType(parsed_geom) IN ('POLYGON', 'MULTIPOLYGON') THEN
            RETURN ST_MakeValid(parsed_geom);
        END IF;
    EXCEPTION WHEN OTHERS THEN
        RETURN NULL;
    END;

    RETURN NULL;
END;
$$;

CREATE OR REPLACE FUNCTION trackpro_sync_geofence_geom()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    NEW.geom := trackpro_geofence_geom(NEW.geofence_type, NEW.geometry_json, NEW.center_lng, NEW.center_lat, NEW.radius_m);
    NEW.bbox := CASE WHEN NEW.geom IS NULL THEN NULL ELSE ST_Envelope(NEW.geom)::geometry(Polygon, 4326) END;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_geofences_sync_geom ON geofences;
CREATE TRIGGER trg_geofences_sync_geom
BEFORE INSERT OR UPDATE OF geofence_type, geometry_json, center_lat, center_lng, radius_m ON geofences
FOR EACH ROW EXECUTE FUNCTION trackpro_sync_geofence_geom();

CREATE OR REPLACE FUNCTION trackpro_rebuild_trip_route(target_trip_id UUID)
RETURNS VOID
LANGUAGE sql
AS $$
    WITH route AS (
        SELECT
            t.id,
            CASE
                WHEN count(te.geom) >= 2 THEN ST_MakeLine(te.geom ORDER BY te.event_time)
                ELSE NULL
            END AS line
        FROM trips t
        LEFT JOIN telemetry_events te
          ON te.device_id = t.device_id
         AND te.geom IS NOT NULL
         AND te.event_time >= t.started_at
         AND (t.ended_at IS NULL OR te.event_time <= t.ended_at)
        WHERE t.id = target_trip_id
        GROUP BY t.id
    )
    UPDATE trips t
       SET route_geom = route.line,
           route_distance_m = CASE WHEN route.line IS NULL THEN NULL ELSE ST_Length(route.line::geography) END
      FROM route
     WHERE t.id = route.id;
$$;

UPDATE telemetry_events
   SET geom = trackpro_point_from_lng_lat(longitude, latitude)
 WHERE geom IS NULL AND latitude IS NOT NULL AND longitude IS NOT NULL;

UPDATE locations
   SET geom = trackpro_point_from_lng_lat(longitude, latitude)
 WHERE geom IS NULL;

UPDATE device_alerts
   SET geom = trackpro_point_from_lng_lat(longitude, latitude)
 WHERE geom IS NULL AND latitude IS NOT NULL AND longitude IS NOT NULL;

UPDATE dashcam_events
   SET geom = trackpro_point_from_lng_lat(longitude, latitude)
 WHERE geom IS NULL AND latitude IS NOT NULL AND longitude IS NOT NULL;

UPDATE geofences
   SET geom = trackpro_geofence_geom(geofence_type, geometry_json, center_lng, center_lat, radius_m),
       bbox = CASE
           WHEN trackpro_geofence_geom(geofence_type, geometry_json, center_lng, center_lat, radius_m) IS NULL THEN NULL
           ELSE ST_Envelope(trackpro_geofence_geom(geofence_type, geometry_json, center_lng, center_lat, radius_m))::geometry(Polygon, 4326)
       END
 WHERE geom IS NULL;

CREATE INDEX IF NOT EXISTS idx_telemetry_events_geom ON telemetry_events USING gist (geom);
CREATE INDEX IF NOT EXISTS idx_locations_geom ON locations USING gist (geom);
CREATE INDEX IF NOT EXISTS idx_device_alerts_geom ON device_alerts USING gist (geom);
CREATE INDEX IF NOT EXISTS idx_dashcam_events_geom ON dashcam_events USING gist (geom);
CREATE INDEX IF NOT EXISTS idx_geofences_geom ON geofences USING gist (geom);
CREATE INDEX IF NOT EXISTS idx_geofences_bbox ON geofences USING gist (bbox);
CREATE INDEX IF NOT EXISTS idx_trips_route_geom ON trips USING gist (route_geom);

-- Extension installation and ownership belong to new-cluster bootstrap.
-- Do not require extension-owner privileges for application schema migrations.
COMMENT ON COLUMN telemetry_events.geom IS 'PostGIS GPS point generated from longitude/latitude, SRID 4326.';
COMMENT ON COLUMN locations.geom IS 'PostGIS GPS point generated from longitude/latitude, SRID 4326.';
COMMENT ON COLUMN geofences.geom IS 'PostGIS circle/polygon geometry used for spatial geofence calculations.';
COMMENT ON COLUMN trips.route_geom IS 'PostGIS route LineString rebuilt from trip telemetry points.';
