#!/usr/bin/env bash
# One-command update: fetch main, fast-forward a clean checkout, deploy its CI image tag.
# Does not stash changes, reset files, build on the VPS, or change database contents itself.
set -Eeuo pipefail
umask 077
main() {
REPO_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
if [[ "${1:-}" = --help ]]; then
    echo 'Usage: sudo bash deploy/update.sh [--allow-maintenance-migrations]'
    exit 0
fi
[[ $# -eq 0 || ( $# -eq 1 && "$1" = --allow-maintenance-migrations ) ]] || { echo 'Unknown deployment option' >&2; exit 1; }
[[ $(id -u) -eq 0 ]] || { echo 'Run as root (sudo)' >&2; exit 1; }
exec 8>/run/smarttracker-update.lock
flock -n 8 || { echo 'Another update is running' >&2; exit 1; }
# Share the release lock while updating files, then hand off to the release script.
exec 9>/run/smarttracker-deploy.lock
flock -n 9 || { echo 'Another deployment is running' >&2; exit 1; }
cd "$REPO_DIR"
[[ -z $(git status --porcelain) ]] || { echo 'Checkout has local changes; resolve them before updating' >&2; exit 1; }
[[ $(git remote get-url origin) = git@github.com:backendsmarttracker-wq/SmartTracker.git ]] || { echo 'Unexpected repository origin' >&2; exit 1; }
git fetch origin main
# Bind-mounted source configuration must remain readable by unprivileged containers.
# The private umask is restored when this subshell exits; secrets are outside the checkout.
(umask 022; git merge --ff-only origin/main)
[[ $(git rev-parse HEAD) = $(git rev-parse origin/main) ]] || { echo 'Local commits differ from origin/main; refusing unpublished release' >&2; exit 1; }
# Exec reads the new release script from the beginning after any Git update.
# The release script reuses the inherited lock rather than opening it again.
export SMARTTRACKER_DEPLOY_LOCK_HELD=yes
exec bash "$REPO_DIR/deploy/deploy.sh" "$(git rev-parse HEAD)" "$@"
}
main "$@"
