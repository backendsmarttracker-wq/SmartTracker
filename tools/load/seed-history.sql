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
ANALYZE telemetry_events;
SELECT count(*) AS seeded_rows FROM telemetry_events;
