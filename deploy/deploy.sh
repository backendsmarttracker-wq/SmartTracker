#!/usr/bin/env bash
# Smart Tracker release script (single VPS). Run as root from the repository checkout.
#
#   deploy.sh <git-sha>                     release a CI-accepted image tag
#   deploy.sh <git-sha> --allow-maintenance-migrations
#                                           permit blocking index migrations (V45/V46/V48) on a large
#                                           telemetry table; only inside an announced maintenance window
#   deploy.sh --rollback                    return API/web to the previously recorded tag (no DB changes)
#   deploy.sh --status                      print recorded tags and service health
#
# Order: preflight -> pull -> data services -> D5 guard -> migrate (abort on failure) -> grants
#        -> refresh services -> health checks -> record state; on failed health: roll back images.
# Migrations are forward-only. Rollback never touches database data or schema; releases must keep
# the previous application version compatible with the new schema (expand, then contract later).
set -Eeuo pipefail
umask 077

DEPLOY_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO_DIR=$(cd "$DEPLOY_DIR/.." && pwd)
ENV_FILE=${SMARTTRACKER_ENV_FILE:-/etc/smarttracker/smarttracker.env}
OVERRIDE_FILE=${SMARTTRACKER_OVERRIDE_FILE:-/etc/smarttracker/compose.override.yml}
STATE_DIR=${SMARTTRACKER_STATE_DIR:-/var/lib/smarttracker}
STATE_FILE="$STATE_DIR/release.state"
GUARD_ROWS=${MIGRATION_GUARD_ROWS:-500000}
MIN_FREE_GB=${DEPLOY_MIN_FREE_GB:-5}
HEALTH_TIMEOUT=${DEPLOY_HEALTH_TIMEOUT:-300}
BACKUP_ROOT=${DEPLOY_BACKUP_DIR:-/var/backups/smarttracker/releases}
GRANTS_SQL="$REPO_DIR/backend/deploy/security/02-application-grants.sql"

log() { printf '%s deploy: %s\n' "$(date -u +%FT%TZ)" "$*"; logger -t smarttracker-deploy -- "$*" 2>/dev/null || true; }
die() { log "ERROR: $*"; exit 1; }
trap 'log "ERROR: command failed at line $LINENO (exit $?)"' ERR

# Reads one value from the env file without sourcing it (values may contain shell metacharacters).
env_value() {
    local line
    line=$(grep -E "^$1=" "$ENV_FILE" | tail -n 1 || true)
    printf '%s' "${line#*=}"
}

backup_mode() { local mode; mode=$(env_value DEPLOY_BACKUP_MODE); printf '%s' "${mode:-offsite}"; }

compose() {
    local files=(-f "$DEPLOY_DIR/compose.yml")
    if [ "$(env_value METTAX_PORTS_ENABLED)" = "true" ]; then files+=(-f "$DEPLOY_DIR/compose.mettax.yml"); fi
    if [ "$(env_value VIDEO_RECORDER_ENABLED)" = "true" ]; then files+=(-f "$DEPLOY_DIR/compose.recorder.yml"); fi
    if [ "$(env_value VIDEO_LIVE_ENABLED)" = "true" ]; then files+=(-f "$DEPLOY_DIR/compose.video.yml"); fi
    if [ -f "$OVERRIDE_FILE" ]; then files+=(-f "$OVERRIDE_FILE"); fi
    docker compose --project-directory "$DEPLOY_DIR" --env-file "$ENV_FILE" "${files[@]}" "$@"
}

state_get() {
    if [ -f "$STATE_FILE" ]; then grep -E "^$1=" "$STATE_FILE" | tail -n 1 | cut -d= -f2- || true; fi
}
state_set() {
    local current=$1 previous=$2 tmp fingerprint
    fingerprint=$(state_get env_fingerprint)
    tmp=$(mktemp "$STATE_DIR/.release.XXXXXX")
    printf 'current=%s\nprevious=%s\nupdated=%s\n' "$current" "$previous" "$(date -u +%FT%TZ)" > "$tmp"
    [ -z "$fingerprint" ] || printf 'env_fingerprint=%s\n' "$fingerprint" >> "$tmp"
    mv "$tmp" "$STATE_FILE"
}
state_value() { state_get "$1"; }
state_set_value() {  # state_set_value <key> <value>: replace one key, keep the rest
    local tmp
    tmp=$(mktemp "$STATE_DIR/.release.XXXXXX")
    if [ -f "$STATE_FILE" ]; then grep -vE "^$1=" "$STATE_FILE" > "$tmp" || true; fi
    printf '%s=%s\n' "$1" "$2" >> "$tmp"
    mv "$tmp" "$STATE_FILE"
}

profiles() {
    local list=()
    if [ "$(env_value TRACKPRO_MQTT_ENABLED)" = "true" ]; then list+=(mqtt); fi
    (IFS=,; printf '%s' "${list[*]:-}")
}

preflight() {
    [ "$(id -u)" -eq 0 ] || die "run as root (sudo)"
    command -v docker >/dev/null || die "docker is not installed"
    docker compose version >/dev/null 2>&1 || die "docker compose v2 plugin is missing"
    command -v curl >/dev/null || die "curl is missing"
    command -v flock >/dev/null || die "flock is missing"
    command -v git >/dev/null || die "git is missing"
    [[ "$MIN_FREE_GB" =~ ^[1-9][0-9]*$ ]] || die "DEPLOY_MIN_FREE_GB must be a positive integer"
    [[ "$HEALTH_TIMEOUT" =~ ^[1-9][0-9]*$ ]] || die "DEPLOY_HEALTH_TIMEOUT must be a positive integer"
    [[ "$GUARD_ROWS" =~ ^[0-9]+$ ]] || die "MIGRATION_GUARD_ROWS must be a nonnegative integer"
    [ -f "$ENV_FILE" ] || die "environment file $ENV_FILE not found (copy deploy/env.example)"
    local owner mode
    owner=$(stat -c %U "$ENV_FILE"); mode=$(stat -c %a "$ENV_FILE")
    [ "$owner" = root ] || die "$ENV_FILE must be owned by root"
    case "$mode" in 600|400) ;; *) die "$ENV_FILE must be mode 600 (is $mode)";; esac
    local name missing=()
    for name in GHCR_REPOSITORY APP_DOMAIN API_DOMAIN DEVICE_HOSTNAME POSTGRES_BOOTSTRAP_PASSWORD \
                TRACKPRO_DB_MIGRATION_PASSWORD TRACKPRO_DB_PASSWORD TRACCAR_DB_PASSWORD REDIS_PASSWORD \
                TRACKPRO_JWT_SECRET TRACKPRO_DEVICE_SECRET_KEY TRACKPRO_ALLOWED_ORIGINS WEB_ALLOWED_ORIGINS; do
        [ -n "$(env_value "$name")" ] || missing+=("$name")
    done
    [ ${#missing[@]} -eq 0 ] || die "missing values in $ENV_FILE: ${missing[*]}"
    case "$(backup_mode)" in
        offsite)
            command -v rclone >/dev/null || die "rclone is required for offsite pre-release backups"
            [ -n "$(env_value BACKUP_REMOTE)" ] || die "BACKUP_REMOTE is required in offsite backup mode" ;;
        local) log "local backup mode configured: VPS loss would also lose these backups" ;;
        *) die "DEPLOY_BACKUP_MODE must be offsite or local" ;;
    esac
    case ",$(env_value TRACKPRO_ALLOWED_ORIGINS)," in
        *",https://$(env_value APP_DOMAIN),"*) ;;
        *) die "TRACKPRO_ALLOWED_ORIGINS must include https://$(env_value APP_DOMAIN) (same-origin WebSocket)";;
    esac
    local free_gb
    free_gb=$(df -BG --output=avail /var/lib/docker 2>/dev/null | tail -n 1 | tr -dc '0-9')
    [ "${free_gb:-0}" -ge "$MIN_FREE_GB" ] || die "less than ${MIN_FREE_GB} GB free for Docker"
    [ -f "$GRANTS_SQL" ] || die "grant script not found at $GRANTS_SQL"
    mkdir -p "$STATE_DIR"; chmod 700 "$STATE_DIR"
    compose config -q || die "compose configuration is invalid"
}

# A release-specific backup is never overwritten by the next deployment. Reading the
# archive catalogue checks its structure; scheduled restore drills remain necessary.
backup_before_migrations() {
    local out db exists remote mode
    mode=$(backup_mode)
    case "$mode" in offsite|local) ;; *) die "invalid pre-release backup mode";; esac
    remote=$(env_value BACKUP_REMOTE)
    if [ "$mode" = offsite ]; then
        [ -n "$remote" ] || die "BACKUP_REMOTE is required for a verified offsite pre-release backup"
        command -v rclone >/dev/null || die "rclone is required for pre-release backups"
    fi
    install -d -m 0700 "$BACKUP_ROOT" || die "cannot create release backup directory"
    out=$(mktemp -d "$BACKUP_ROOT/$(date -u +%Y%m%dT%H%M%SZ)-${IMAGE_TAG:0:12}.XXXXXX") || die "cannot create unique backup directory"
    for db in smarttracker smarttracker_traccar; do
        exists=$(psql_admin postgres "SELECT 1 FROM pg_database WHERE datname='$db'") || die "cannot inspect databases before backup"
        if [ "$exists" != 1 ]; then
            [ "$db" = smarttracker_traccar ] && continue
            die "smarttracker database is missing"
        fi
        compose exec -T postgres pg_dump -U postgres -d "$db" -Fc --no-password > "$out/$db.dump.partial" \
            || die "pre-release backup failed for $db; migration not started"
        [ -s "$out/$db.dump.partial" ] || die "empty pre-release backup for $db"
        compose exec -T postgres pg_restore --list < "$out/$db.dump.partial" > /dev/null \
            || die "unreadable pre-release backup for $db"
        mv "$out/$db.dump.partial" "$out/$db.dump"
    done
    compose exec -T postgres pg_dumpall -U postgres --globals-only --no-role-passwords > "$out/globals.sql" \
        || die "database role backup failed"
    (cd "$out" && sha256sum ./*.dump globals.sql > SHA256SUMS && sha256sum --check --quiet SHA256SUMS) \
        || die "backup checksum verification failed"
    if [ "$mode" = local ]; then
        log "pre-release backup verified locally: $out (offsite copy not configured)"
        return 0
    fi
    remote="${remote%/}/releases/$(basename "$out")"
    rclone copy "$out" "$remote" --retries 3 || die "offsite pre-release upload failed"
    rclone check "$out" "$remote" --one-way --download --retries 3 \
        || die "offsite pre-release backup verification failed"
    log "pre-release backup verified locally and offsite: $out"
}

wait_healthy() {
    local service=$1 deadline=$((SECONDS + HEALTH_TIMEOUT)) id status
    while [ $SECONDS -lt $deadline ]; do
        id=$(compose ps -q "$service" 2>/dev/null || true)
        if [ -n "$id" ]; then
            status=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null || echo unknown)
            case "$status" in healthy) return 0;; unhealthy|exited|dead) log "$service is $status"; return 1;; esac
        fi
        sleep 5
    done
    log "$service did not become healthy within ${HEALTH_TIMEOUT}s"
    return 1
}

psql_admin() {  # psql_admin <database> <sql>: superuser over the container-local socket
    compose exec -T postgres psql -X -U postgres -d "$1" -v ON_ERROR_STOP=1 -Atq -c "$2"
}

# D5: V45/V46/V48 build ordinary (blocking) indexes on telemetry_events. Their checksums are fixed,
# so on a large table they may only run inside an announced maintenance window.
migration_guard() {
    local allow=$1 exists pending rows
    exists=$(psql_admin postgres "SELECT 1 FROM pg_database WHERE datname='smarttracker'") || die "cannot query PostgreSQL"
    [ "$exists" = 1 ] || die "database smarttracker does not exist; complete first-time bootstrap (RUNBOOKS.md)"
    exists=$(psql_admin smarttracker "SELECT to_regclass('public.flyway_schema_history') IS NOT NULL AND to_regclass('public.telemetry_events') IS NOT NULL")
    [ "$exists" = t ] || { log "fresh schema: no blocking-index guard needed"; return 0; }
    pending=$(psql_admin smarttracker "SELECT string_agg(v,',') FROM unnest(ARRAY['45','46','48']) v WHERE NOT EXISTS (SELECT 1 FROM flyway_schema_history h WHERE h.version=v AND h.success)")
    [ -n "$pending" ] || return 0
    rows=$(psql_admin smarttracker "SELECT CASE WHEN c.reltuples >= 0 THEN c.reltuples::bigint ELSE (SELECT count(*) FROM telemetry_events) END FROM pg_class c WHERE c.oid='public.telemetry_events'::regclass")
    log "pending blocking-index migrations V${pending//,/,V}; telemetry_events ~${rows} rows (threshold ${GUARD_ROWS})"
    if [ "${rows:-0}" -gt "$GUARD_ROWS" ] && [ "$allow" != yes ]; then
        die "refusing: these migrations lock telemetry ingest on a large table. Re-run inside a maintenance window with --allow-maintenance-migrations"
    fi
}

run_migrations() {
    log "running one-shot migration job for $IMAGE_TAG"
    compose run --rm --no-deps migrate || die "migration failed; running services were not changed (forward-only: review before retrying)"
    log "applying reviewed application grants as the migration owner"
    compose exec -T postgres psql -X -U smarttracker_migrator -d smarttracker -v ON_ERROR_STOP=1 -q -f - < "$GRANTS_SQL" \
        || die "grant script failed; running services were not changed"
}

smoke_checks() {
    curl -fsS --max-time 5 http://127.0.0.1:8080/actuator/health | grep -q '"UP"' || { log "API health endpoint is not UP"; return 1; }
    if [ "$(env_value NGINX_MODE)" != bootstrap ]; then
        local app code
        app=$(env_value APP_DOMAIN)
        code=$(curl -sS -o /dev/null -w '%{http_code}' --max-time 10 --resolve "$app:443:127.0.0.1" "https://$app/login" || true)
        [ "$code" = 200 ] || { log "https://$app/login via local nginx returned $code"; return 1; }
    fi
}

running_tag() {  # running_tag <service>: image tag of the running container, or nothing
    local id
    id=$(compose ps -q "$1" 2>/dev/null | head -n 1)
    [ -n "$id" ] || return 0
    docker inspect -f '{{.Config.Image}}' "$id" 2>/dev/null | sed 's/.*://'
}

env_fingerprint() { sha256sum "$ENV_FILE" | cut -c1-64; }

# The backend owns the tracker ports, so it cannot run twice: restarting it is a short API gap. Skip it
# when nothing it runs on changed: backend code, the compose file and the server env are all the same.
backend_needs_restart() {
    local running=$1 tag=$2
    [ "${FORCE_RESTART:-0}" = 1 ] && return 0
    [ -n "$running" ] || return 0
    [ "$running" = "$tag" ] && return 1
    git -C "$REPO_DIR" cat-file -e "$running^{commit}" 2>/dev/null || return 0
    git -C "$REPO_DIR" diff --quiet "$running" "$tag" -- backend deploy/compose.yml deploy/compose.mettax.yml deploy/compose.recorder.yml deploy/compose.video.yml deploy/mediamtx.yml || return 0
    [ "$(state_value env_fingerprint)" = "$(env_fingerprint)" ] || return 0
    return 1
}

# The web app is stateless: start the new container beside the old one, wait for it to be healthy, let
# nginx see both, then retire the old one. Users never hit a gap.
swap_web() {
    local old new deadline status image
    image="ghcr.io/$(env_value GHCR_REPOSITORY)/web:$IMAGE_TAG"
    old=$(compose ps -q web 2>/dev/null | head -n 1)
    if [ -z "$old" ]; then compose up -d --no-deps web || return 1; wait_healthy web; return; fi
    if [ "$(docker inspect -f '{{.Config.Image}}' "$old" 2>/dev/null)" = "$image" ]; then return 0; fi
    log "starting new web container beside the running one"
    compose up -d --no-deps --no-recreate --scale web=2 web || return 1
    new=$(compose ps -q web | grep -v "^$old" | head -n 1)
    [ -n "$new" ] || { log "new web container did not start"; return 1; }
    deadline=$((SECONDS + HEALTH_TIMEOUT))
    while [ $SECONDS -lt $deadline ]; do
        status=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$new" 2>/dev/null || echo unknown)
        [ "$status" = healthy ] && break
        case "$status" in unhealthy|exited|dead) log "new web container is $status"; docker rm -f "$new" >/dev/null 2>&1; return 1;; esac
        sleep 3
    done
    [ "$status" = healthy ] || { log "new web container not healthy in time"; docker rm -f "$new" >/dev/null 2>&1; return 1; }
    sleep 8   # nginx re-resolves "web" every 5 s, so it is already sending traffic to both
    docker stop -t 20 "$old" >/dev/null && docker rm "$old" >/dev/null
    log "web switched to $IMAGE_TAG without downtime"
}

refresh_services() {
    # Explicitly propagate failures: this function is called inside an `if`, where
    # Bash disables errexit even for commands inside the function.
    local service running others
    running=$(running_tag backend)
    if backend_needs_restart "$running" "$IMAGE_TAG"; then
        unset BACKEND_IMAGE_TAG
        log "backend changed: restarting it (short API gap)"
    else
        export BACKEND_IMAGE_TAG=$running
        log "backend unchanged: keeping $running running"
    fi
    others=$(COMPOSE_PROFILES=$(profiles) compose config --services | grep -vxE 'web|migrate')
    # shellcheck disable=SC2086
    COMPOSE_PROFILES=$(profiles) compose up -d --no-deps $others || return 1
    for service in postgres redis backend traccar; do wait_healthy "$service" || return 1; done
    swap_web || return 1
    # Templates are rendered only when nginx starts, so a changed nginx config needs a (one-second) recreate;
    # otherwise a reload picks up changed snippets with no interruption at all.
    local deployed
    deployed=$(state_get current)
    if [ -z "$deployed" ] || ! git -C "$REPO_DIR" cat-file -e "$deployed^{commit}" 2>/dev/null \
        || ! git -C "$REPO_DIR" diff --quiet "$deployed" "$IMAGE_TAG" -- deploy/nginx; then
        compose up -d --no-deps --force-recreate nginx || return 1
    elif compose exec -T nginx nginx -t >/dev/null 2>&1; then
        compose exec -T nginx nginx -s reload >/dev/null 2>&1 || log "nginx reload skipped"
    fi
    wait_healthy nginx || return 1
    state_set_value env_fingerprint "$(env_fingerprint)"
    smoke_checks
}

local_release_images() {
    local repo; repo=$(env_value GHCR_REPOSITORY)
    docker image inspect "ghcr.io/$repo/backend:$1" "ghcr.io/$repo/web:$1" >/dev/null 2>&1
}

release() {
    local tag=$1 allow=$2 previous
    [[ "$tag" =~ ^[0-9a-f]{40}$ ]] || die "image tag must be a full 40-character git SHA"
    [ "$(git -C "$REPO_DIR" rev-parse HEAD)" = "$tag" ] || die "checkout HEAD must match the release image tag"
    [ -z "$(git -C "$REPO_DIR" status --porcelain)" ] || die "checkout has local changes; commit or resolve them before releasing"
    previous=$(state_get current)
    export IMAGE_TAG=$tag
    log "release $tag (previous: ${previous:-none})"
    if local_release_images "$tag"; then
        # Built on this server by deploy/build-on-server.sh: nothing to pull for the application images.
        log "using application images built on this server for $tag"
    else
        COMPOSE_PROFILES=$(profiles) compose --profile release pull --quiet || die "image pull failed (check the read-only registry token)"
    fi
    compose up -d postgres redis
    wait_healthy postgres || die "postgres is not healthy"
    wait_healthy redis || die "redis is not healthy"
    migration_guard "$allow"
    backup_before_migrations
    run_migrations
    if refresh_services; then
        state_set "$tag" "${previous:-}"
        log "release $tag healthy"
        return 0
    fi
    log "release $tag failed health checks"
    if [ -n "$previous" ]; then
        log "rolling back application images to $previous (database left as migrated)"
        export IMAGE_TAG=$previous
        if refresh_services; then log "rollback to $previous healthy"; else log "rollback to $previous ALSO unhealthy: follow the incident checklist"; fi
    else
        log "no previous release recorded; nothing to roll back to"
    fi
    exit 1
}

rollback() {
    local current previous
    current=$(state_get current); previous=$(state_get previous)
    [ -n "$previous" ] || die "no previous release recorded"
    export IMAGE_TAG=$previous
    log "manual rollback from ${current:-unknown} to $previous (no database changes)"
    local_release_images "$previous" || compose pull --quiet backend web
    refresh_services || die "rollback target is unhealthy"
    state_set "$previous" "$current"
}

status() {
    printf 'current=%s\nprevious=%s\n' "$(state_get current)" "$(state_get previous)"
    compose ps
}

main() {
    if [ "${SMARTTRACKER_DEPLOY_LOCK_HELD:-}" != yes ]; then exec 9>/run/smarttracker-deploy.lock; fi
    flock -n 9 || die "another deployment is running"
    case "${1:-}" in
        --status) IMAGE_TAG=$(state_get current); export IMAGE_TAG=${IMAGE_TAG:-none}; status ;;
        --rollback) IMAGE_TAG=$(state_get current); export IMAGE_TAG=${IMAGE_TAG:-none}; preflight; rollback ;;
        ""|-h|--help) sed -n '2,16p' "$0" ;;
        *)
            local allow=no
            if [ "${2:-}" = --allow-maintenance-migrations ]; then allow=yes; elif [ -n "${2:-}" ]; then die "unknown option ${2}"; fi
            export IMAGE_TAG=$1
            preflight
            release "$1" "$allow" ;;
    esac
}

if [[ "${BASH_SOURCE[0]}" = "$0" ]]; then main "$@"; fi
