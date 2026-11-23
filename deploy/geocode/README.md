# Regional reverse geocoding

This optional stack is sized for the 16 GB VPS. It has its own PostgreSQL volume,
an 8 GB memory cap and two CPU cores. It does not use the application's database.
It imports Nigeria, Ghana and Niger, in reverse-only mode. Its HTTP and database
ports are private to the `smarttracker_data` network; no host ports are published.

1. Run `sudo bash deploy/geocode/prepare.sh`. This downloads Geofabrik extracts,
   verifies their published checksums and merges shared boundary objects with osmium.
2. Create `/etc/smarttracker/geocode.env` (root, mode 0600) containing a unique
   random `NOMINATIM_PASSWORD`. Do not reuse an application database password.
3. Start with `sudo docker compose --env-file /etc/smarttracker/geocode.env -f deploy/geocode/compose.yml up -d`.
4. Wait for a healthy import, then run
   `docker compose --env-file /etc/smarttracker/geocode.env -f deploy/geocode/compose.yml exec -T nominatim curl -fsS 'http://127.0.0.1:8080/reverse?format=jsonv2&lat=6.5244&lon=3.3792'`.
   Also verify a point in Ghana and Niger. Docker's internal network intentionally
   does not publish the API to the host.
5. Set `TRACKPRO_GEOCODE_NOMINATIM_URL=http://smarttracker-nominatim:8080` in the
   private application environment and release through `deploy/update.sh`.

The combined extract is a snapshot. Automatic replication is deliberately absent:
the countries have separate replication streams. To refresh, prepare a merged
snapshot and import into a separate new volume before switching the endpoint.
Keep the active volume until the replacement passes all three country checks.
Do not delete a volume to refresh a running service.

Labels are cached in Redis and PostgreSQL. Reports share the same provider budget
as the fleet view and preserve coordinates when an address is unavailable.
OpenStreetMap contributors must be credited wherever labels are displayed or exported.

The geocoder is rebuildable from public extracts; its snapshot is not part of the
application backup. Existing backup policy for fleet data is unchanged.
