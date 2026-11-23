# Regional reverse geocoding

This optional stack is sized for the 16 GB VPS. It has its own PostgreSQL volume,
an 8 GB memory cap and two CPU cores. It does not use the application's database.
It imports Nigeria, Ghana and Niger, in reverse-only mode. The HTTP port is bound
to localhost; the backend uses the private `smarttracker_data` network.

1. Run `sudo bash deploy/geocode/prepare.sh`. This downloads Geofabrik extracts,
   verifies their published checksums and merges shared boundary objects with osmium.
2. Create `/etc/smarttracker/geocode.env` (root, mode 0600) containing a unique
   random `NOMINATIM_PASSWORD`. Do not reuse an application database password.
3. Start with `sudo docker compose --env-file /etc/smarttracker/geocode.env -f deploy/geocode/compose.yml up -d`.
4. Wait for a healthy import, then test `/reverse?format=jsonv2&lat=6.5244&lon=3.3792`
   on `http://127.0.0.1:8091`, as well as a point in Ghana and Niger.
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
