#!/usr/bin/env bash
# CI only: runs the pinned Redis image exactly as compose does (uid 999:1000, read-only, tmpfs auth file).
set -euo pipefail
image=$1
root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
docker run -d --name redisconf --user 999:1000 --read-only \
    --tmpfs /run/redis-auth:size=1m,mode=0700,uid=999,gid=1000 --tmpfs /data:uid=999,gid=1000 \
    -e REDISCLI_AUTH="$(openssl rand -hex 16)" \
    -v "$root/deploy/redis/redis.conf:/usr/local/etc/redis/redis.conf:ro" \
    --entrypoint sh "$image" -c \
    'umask 077 && printf "requirepass \"%s\"\n" "$REDISCLI_AUTH" > /run/redis-auth/auth.conf && exec redis-server /usr/local/etc/redis/redis.conf' >/dev/null
trap 'docker logs redisconf 2>&1 | tail -n 20; docker rm -f redisconf >/dev/null' EXIT
for _ in $(seq 1 20); do
    if docker exec redisconf redis-cli ping 2>/dev/null | grep -q PONG; then break; fi
    sleep 1
done
docker exec redisconf redis-cli ping | grep -q PONG
docker exec redisconf redis-cli info memory | grep -q 'maxmemory_policy:volatile-lru'
docker exec redisconf redis-cli info persistence | grep -q 'aof_enabled:1'
if docker exec -e REDISCLI_AUTH= redisconf redis-cli ping 2>/dev/null | grep -q PONG; then
    echo 'Redis accepted an unauthenticated client' >&2; exit 1
fi
echo 'Redis configuration OK'
