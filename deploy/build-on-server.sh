#!/usr/bin/env bash
# Builds the release images on this server from the clean checkout at HEAD, without hosted CI runners.
# The images get the same names and full-SHA tags the registry would use, so deploy.sh releases them unchanged.
#   sudo bash deploy/build-on-server.sh            # builds backend and web for HEAD
#   sudo bash deploy/build-on-server.sh --reuse-web <previous-sha>
#        re-tags an already built web image when only the API changed since <previous-sha>
# Verification (tests, lint, type checks, web build) runs before pushing, on the developer's machine.
set -Eeuo pipefail
umask 077
REPO_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
ENV_FILE=${SMARTTRACKER_ENV_FILE:-/etc/smarttracker/smarttracker.env}
log() { printf '%s build: %s\n' "$(date -u +%FT%TZ)" "$*"; }
die() { log "ERROR: $*"; exit 1; }
value() { grep -E "^$1=" "$ENV_FILE" | tail -n1 | cut -d= -f2- | tr -d '"'; }

[[ $(id -u) -eq 0 ]] || die "run as root (sudo)"
cd "$REPO_DIR"
[[ -z $(git status --porcelain) ]] || die "checkout has local changes; images must come from a committed revision"
sha=$(git rev-parse HEAD)
repo=$(value GHCR_REPOSITORY); [[ -n "$repo" ]] || die "GHCR_REPOSITORY is not set in $ENV_FILE"
backend="ghcr.io/$repo/backend:$sha" web="ghcr.io/$repo/web:$sha"

log "building $backend"
nice -n 10 docker build --pull -t "$backend" backend

if [[ "${1:-}" = --reuse-web ]]; then
    previous=${2:-}; [[ "$previous" =~ ^[0-9a-f]{40}$ ]] || die "--reuse-web needs the full SHA of an existing release"
    git diff --quiet "$previous" "$sha" -- web || die "web/ changed since $previous; build the web image instead"
    docker image inspect "ghcr.io/$repo/web:$previous" >/dev/null 2>&1 || docker pull --quiet "ghcr.io/$repo/web:$previous" >/dev/null \
        || die "web image $previous is not available"
    docker tag "ghcr.io/$repo/web:$previous" "$web"
    log "web unchanged since $previous: re-tagged as $web"
else
    log "building $web"
    nice -n 10 docker build --pull --build-arg NEXT_PUBLIC_MAPBOX_TOKEN="$(value NEXT_PUBLIC_MAPBOX_TOKEN)" -t "$web" web
fi
log "images ready for $sha; release with: sudo bash deploy/deploy.sh $sha"
