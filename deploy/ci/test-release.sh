#!/usr/bin/env bash
# Isolated release regression checks. No Docker daemon, database, SSH or credentials used.
set -Eeuo pipefail
DEPLOY_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
if [ $# -eq 0 ]; then
    for test in compose_failure backup_failure corrupt_archive offsite_failure local_backup rollback success wrong_revision dirty_checkout; do
        bash "$0" "$test"
        echo "PASS: $test"
    done
    exit 0
fi
# shellcheck source=../deploy.sh
source "$DEPLOY_DIR/deploy.sh"
TEST_DIR=$(mktemp -d)
trap 'rm -rf -- "$TEST_DIR"' EXIT
EVENTS="$TEST_DIR/events"
touch "$EVENTS"
log() { :; }
event() { echo "$*" >> "$EVENTS"; }
assert_absent() { if grep -q "$1" "$EVENTS"; then echo "Unexpected event: $1" >&2; exit 1; fi; }
TAG=1111111111111111111111111111111111111111
PREVIOUS=2222222222222222222222222222222222222222
git() { if [[ "$*" = *rev-parse* ]]; then echo "$TAG"; fi; }
state_get() { echo "$PREVIOUS"; }
state_set() { event "state $*"; }
profiles() { :; }
migration_guard() { event guard; }
wait_healthy() { event "healthy $1"; }
run_migrations() { event migrate; }
smoke_checks() { :; }
compose() { event "compose $*"; }
env_value() { case "$1" in BACKUP_REMOTE) echo 'offsite:test-backups';; DEPLOY_BACKUP_MODE) echo offsite;; esac; }
export BACKUP_ROOT="$TEST_DIR/backups"
export IMAGE_TAG=$TAG
psql_admin() { echo 1; }
rclone() { event "rclone $1"; }

case "$1" in
    compose_failure)
        compose() { return 9; }
        if refresh_services; then echo 'Compose failure was swallowed' >&2; exit 1; fi
        [[ ! -s "$EVENTS" ]]
        ;;
    backup_failure)
        backup_before_migrations() { die 'simulated backup failure'; }
        if (release "$TAG" no); then echo 'Release accepted a failed backup' >&2; exit 1; fi
        assert_absent '^migrate$'
        assert_absent '^state '
        ;;
    corrupt_archive|offsite_failure|local_backup)
        compose() {
            case "$*" in
                *pg_dumpall*) echo 'mock roles' ;;
                *pg_dump*) echo 'mock archive' ;;
                *pg_restore*) event restore; [[ "$TEST_CASE" != corrupt_archive ]] ;;
            esac
        }
        TEST_CASE=$1
        if [[ "$1" = local_backup ]]; then
            env_value() { if [[ "$1" = DEPLOY_BACKUP_MODE ]]; then echo local; fi; }
        fi
        rclone() { event "rclone $1"; [[ "$TEST_CASE" != offsite_failure || "$1" != check ]]; }
        if [[ "$1" = local_backup ]]; then
            backup_before_migrations
            assert_absent '^rclone '
            find "$BACKUP_ROOT" -name SHA256SUMS | grep -q .
            exit 0
        fi
        if (backup_before_migrations); then echo 'Backup failure was accepted' >&2; exit 1; fi
        grep -q '^restore$' "$EVENTS"
        if [[ "$1" = corrupt_archive ]]; then assert_absent '^rclone '; else grep -q '^rclone check$' "$EVENTS"; fi
        ;;
    rollback)
        backup_before_migrations() { event backup; }
        refresh_services() { event "refresh $IMAGE_TAG"; [[ "$IMAGE_TAG" = "$PREVIOUS" ]]; }
        if (release "$TAG" no); then echo 'Failed release returned success' >&2; exit 1; fi
        grep -q "^refresh $PREVIOUS$" "$EVENTS"
        assert_absent '^state '
        ;;
    success)
        backup_before_migrations() { event backup; }
        refresh_services() { event refresh; }
        release "$TAG" no
        actual=$(grep -E '^(guard|backup|migrate|refresh|state)' "$EVENTS")
        expected=$(printf 'guard\nbackup\nmigrate\nrefresh\nstate %s %s' "$TAG" "$PREVIOUS")
        [[ "$actual" = "$expected" ]]
        ;;
    wrong_revision|dirty_checkout)
        TEST_CASE=$1
        git() {
            if [[ "$*" = *rev-parse* ]]; then
                if [[ "$TEST_CASE" = wrong_revision ]]; then echo "$PREVIOUS"; else echo "$TAG"; fi
            elif [[ "$*" = *status* ]]; then echo ' M local-change'; fi
        }
        if (release "$TAG" no); then echo 'Unsafe checkout was accepted' >&2; exit 1; fi
        [[ ! -s "$EVENTS" ]]
        ;;
    *) exit 1 ;;
esac
