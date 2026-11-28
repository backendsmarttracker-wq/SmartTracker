-- Share options: a live link follows the vehicle; a snapshot link pins the position at creation.
-- A link can start later. Details beyond the position are shown only when chosen; existing links stay minimal.
ALTER TABLE location_shares ADD COLUMN share_type varchar(10) NOT NULL DEFAULT 'LIVE' CHECK (share_type IN ('LIVE','SNAPSHOT'));
ALTER TABLE location_shares ADD COLUMN starts_at timestamp with time zone;
ALTER TABLE location_shares ADD COLUMN label varchar(80);
ALTER TABLE location_shares ADD COLUMN snap_latitude double precision;
ALTER TABLE location_shares ADD COLUMN snap_longitude double precision;
ALTER TABLE location_shares ADD COLUMN snap_recorded_at timestamp with time zone;
ALTER TABLE location_shares ADD COLUMN show_name boolean NOT NULL DEFAULT false;
ALTER TABLE location_shares ADD COLUMN show_plate boolean NOT NULL DEFAULT false;
ALTER TABLE location_shares ADD COLUMN show_speed boolean NOT NULL DEFAULT false;
ALTER TABLE location_shares ADD COLUMN show_address boolean NOT NULL DEFAULT false;
