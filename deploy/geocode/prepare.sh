#!/usr/bin/env bash
# Nigeria, Ghana and Niger only. This prepares a NEW regional database and never modifies the app database.
set -Eeuo pipefail
[[ $(id -u) -eq 0 ]] || { echo 'Run as root' >&2; exit 1; }
DATA=/var/lib/smarttracker/geocode/imports
install -d -m 755 "$DATA"
if ! command -v osmium >/dev/null; then
  apt-get update -qq
  DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends osmium-tool
fi
cd "$DATA"
for country in nigeria ghana niger; do
  curl --fail --location --retry 3 --silent --show-error "https://download.geofabrik.de/africa/$country-latest.osm.pbf" -o "$country-latest.osm.pbf"
  curl --fail --location --retry 3 --silent --show-error "https://download.geofabrik.de/africa/$country-latest.osm.pbf.md5" -o "$country-latest.osm.pbf.md5"
  md5sum --check "$country-latest.osm.pbf.md5"
done
# merge deduplicates shared OSM objects at country boundaries; never concatenate PBF bytes.
osmium merge nigeria-latest.osm.pbf ghana-latest.osm.pbf niger-latest.osm.pbf -o west-africa.osm.pbf --overwrite
chmod 644 west-africa.osm.pbf
osmium fileinfo west-africa.osm.pbf
