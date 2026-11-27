-- Seeds realistic position history for the simulated trackers of a disposable performance database:
-- :days days at :interval_minutes minute intervals per registered load vehicle. Never run on real data.
\set ON_ERROR_STOP on
INSERT INTO telemetry_events(id,device_id,event_time,received_at,latitude,longitude,speed_kph,heading_deg,satellites,ignition,gps_fix,voltage_mv,ingest_account_id)
SELECT gen_random_uuid(), d.id, ts, ts + interval '2 seconds',
       6.5 + (abs(hashtext(d.id::text)) % 1000) / 10000.0 + sin(extract(epoch FROM ts) / 3600.0) / 100,
       3.3 + (abs(hashtext(d.id::text)) % 777) / 10000.0 + cos(extract(epoch FROM ts) / 3600.0) / 100,
       CASE WHEN extract(hour FROM ts) BETWEEN 6 AND 19 THEN 30 + (extract(minute FROM ts)::int % 40) ELSE 0 END,
       (extract(minute FROM ts)::int * 6) % 360, 9,
       extract(hour FROM ts) BETWEEN 6 AND 19, true, 12600, d.organisation_id
FROM devices d
CROSS JOIN generate_series(now() at time zone 'UTC' - (:'days' || ' days')::interval, now() at time zone 'UTC' - interval '10 minutes', (:'interval_minutes' || ' minutes')::interval) AS ts
WHERE d.name = 'Load vehicle';
-- Seeded rows bypass ingestion, so refresh the maintained latest-state rows the same way V61 backfills them.
-- The running API's background jobs also update these rows: take the table lock first so the bulk upsert cannot deadlock.
BEGIN;
LOCK TABLE device_latest_state IN SHARE ROW EXCLUSIVE MODE;
INSERT INTO device_latest_state(device_id,event_id,event_time,received_at,latitude,longitude,speed_kph,heading_deg,satellites,ignition,voltage_mv,gps_fix)
SELECT DISTINCT ON (t.device_id) t.device_id,t.id,t.event_time,t.received_at,t.latitude,t.longitude,t.speed_kph,t.heading_deg,t.satellites,t.ignition,t.voltage_mv,t.gps_fix
FROM telemetry_events t ORDER BY t.device_id,t.event_time DESC,t.received_at DESC,t.id DESC
ON CONFLICT (device_id) DO UPDATE SET event_id=EXCLUDED.event_id,event_time=EXCLUDED.event_time,received_at=EXCLUDED.received_at,latitude=EXCLUDED.latitude,
  longitude=EXCLUDED.longitude,speed_kph=EXCLUDED.speed_kph,heading_deg=EXCLUDED.heading_deg,satellites=EXCLUDED.satellites,ignition=EXCLUDED.ignition,
  voltage_mv=EXCLUDED.voltage_mv,gps_fix=EXCLUDED.gps_fix;
COMMIT;
ANALYZE telemetry_events;
ANALYZE device_latest_state;
SELECT count(*) AS seeded_rows FROM telemetry_events;
