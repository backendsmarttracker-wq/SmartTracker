-- Server-side reverse geocoding cache. Coordinates are stored rounded to four decimals (about 11 m).
-- Application/reporting role privileges come from the migrator's default privileges (deploy/security).
CREATE TABLE geocode_cache (
    lat_e4 integer NOT NULL CHECK (lat_e4 BETWEEN -900000 AND 900000),
    lon_e4 integer NOT NULL CHECK (lon_e4 BETWEEN -1800000 AND 1800000),
    label text NOT NULL CHECK (char_length(label) BETWEEN 1 AND 300),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (lat_e4, lon_e4)
);
