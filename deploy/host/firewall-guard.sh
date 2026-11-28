#!/usr/bin/env bash
# Re-asserts the Smart Tracker inbound allow list (boot + hourly via systemd) and logs every
# correction to journald (tag smarttracker-firewall). Installed as /usr/local/sbin/smarttracker-firewall-guard.
#
# Configuration: /etc/smarttracker/firewall.env (root, 0600)
#   SSH_PORT=<port>                    required
#   ADMIN_ALLOW_IPS="<cidr> ..."|any   SSH sources (default: any)
#   METTAX_PORTS_ENABLED=true          opens 5016-5018/tcp and 5270-5289/tcp
#   VIDEO_RECORDER_ENABLED=true        opens 5019, 5020, 2121 and 53000-53031/tcp
#   VIDEO_LIVE_ENABLED=true            opens 5264/tcp and 8189/tcp+udp
#   MQTT_TLS_ENABLED=true              opens 8883/tcp
#   TRACCAR_EXTRA_PORTS="5001 5002/udp" extra installed-model gateway ports (tcp unless /udp given)
#
# Docker publishes ports through iptables NAT, bypassing UFW's INPUT rules. The DOCKER-USER chain
# is therefore rebuilt so that only the same allow list reaches published container ports.
set -Euo pipefail

CONF=${FIREWALL_GUARD_CONF:-/etc/smarttracker/firewall.env}
TAG=smarttracker-firewall
CHANGES=0
note() { logger -t "$TAG" -- "$*"; printf '%s\n' "$*"; }
fix() { CHANGES=$((CHANGES + 1)); note "correction: $*"; }

[ "$(id -u)" -eq 0 ] || { echo "run as root" >&2; exit 1; }
[ -f "$CONF" ] || { note "missing $CONF; refusing to guess the SSH port"; exit 1; }
SSH_PORT=$(grep -E '^SSH_PORT=' "$CONF" | tail -n1 | cut -d= -f2- | tr -d '"')
ADMIN_ALLOW_IPS=$(grep -E '^ADMIN_ALLOW_IPS=' "$CONF" | tail -n1 | cut -d= -f2- | tr -d '"')
METTAX_PORTS_ENABLED=$(grep -E '^METTAX_PORTS_ENABLED=' "$CONF" | tail -n1 | cut -d= -f2- | tr -d '"')
VIDEO_RECORDER_ENABLED=$(grep -E '^VIDEO_RECORDER_ENABLED=' "$CONF" | tail -n1 | cut -d= -f2- | tr -d '"')
VIDEO_LIVE_ENABLED=$(grep -E '^VIDEO_LIVE_ENABLED=' "$CONF" | tail -n1 | cut -d= -f2- | tr -d '"')
MQTT_TLS_ENABLED=$(grep -E '^MQTT_TLS_ENABLED=' "$CONF" | tail -n1 | cut -d= -f2- | tr -d '"')
TRACCAR_EXTRA_PORTS=$(grep -E '^TRACCAR_EXTRA_PORTS=' "$CONF" | tail -n1 | cut -d= -f2- | tr -d '"')
[[ "${SSH_PORT:-}" =~ ^[0-9]+$ ]] || { note "SSH_PORT invalid in $CONF"; exit 1; }
ADMIN_ALLOW_IPS=${ADMIN_ALLOW_IPS:-any}

# Public service ports: "<port or range>/<proto>"
PUBLIC=(80/tcp 443/tcp 5023/tcp 5027/tcp 5015/tcp 5263/tcp)
[ "${METTAX_PORTS_ENABLED:-}" = true ] && PUBLIC+=(5016:5018/tcp 5270:5289/tcp)
[ "${VIDEO_RECORDER_ENABLED:-}" = true ] && PUBLIC+=(5019/tcp 5020/tcp 2121/tcp 53000:53031/tcp)
[ "${VIDEO_LIVE_ENABLED:-}" = true ] && PUBLIC+=(5264/tcp 8189/tcp 8189/udp)
[ "${MQTT_TLS_ENABLED:-}" = true ] && PUBLIC+=(8883/tcp)
for p in ${TRACCAR_EXTRA_PORTS:-}; do
    case "$p" in */udp|*/tcp) PUBLIC+=("$p");; *) PUBLIC+=("$p/tcp");; esac
done

# ---- UFW (host INPUT) ---------------------------------------------------------------------
status=$(ufw status verbose 2>/dev/null || true)
if ! grep -q "Status: active" <<<"$status"; then
    fix "ufw was inactive"
    ufw default deny incoming >/dev/null; ufw default allow outgoing >/dev/null
    # SSH first so enabling can never lock the operator out.
    if [ "$ADMIN_ALLOW_IPS" = any ]; then ufw allow "${SSH_PORT}/tcp" comment ssh >/dev/null
    else for ip in $ADMIN_ALLOW_IPS; do ufw allow from "$ip" to any port "$SSH_PORT" proto tcp comment ssh >/dev/null; done; fi
    ufw --force enable >/dev/null
    status=$(ufw status verbose)
fi
grep -q "deny (incoming)" <<<"$status" || { fix "default incoming policy was not deny"; ufw default deny incoming >/dev/null; }
grep -q "deny (routed)" <<<"$status" || { fix "default routed policy was not deny"; ufw default deny routed >/dev/null; }

rules=$(ufw status | sed 's/ (v6)//')
if [ "$ADMIN_ALLOW_IPS" = any ]; then
    grep -qE "^${SSH_PORT}/tcp +ALLOW +Anywhere" <<<"$rules" || { fix "ssh port $SSH_PORT rule missing"; ufw allow "${SSH_PORT}/tcp" comment ssh >/dev/null; }
else
    for ip in $ADMIN_ALLOW_IPS; do
        grep -qE "^${SSH_PORT}/tcp +ALLOW +${ip//./\\.}( |$)" <<<"$rules" || { fix "ssh rule for $ip missing"; ufw allow from "$ip" to any port "$SSH_PORT" proto tcp comment ssh >/dev/null; }
    done
    if grep -qE "^${SSH_PORT}/tcp +ALLOW +Anywhere" <<<"$rules"; then
        fix "ssh was open to anywhere; restricting to ADMIN_ALLOW_IPS"; ufw delete allow "${SSH_PORT}/tcp" >/dev/null || true
    fi
fi
for spec in "${PUBLIC[@]}"; do
    grep -qE "^${spec} +ALLOW +Anywhere" <<<"$rules" || { fix "public rule $spec missing"; ufw allow "$spec" >/dev/null; }
done
# Remove allow rules that are not on the list (ports such as 22, 5432, 6379, 8080, 8082, 3000, 1883).
while read -r spec; do
    [ -n "$spec" ] || continue
    keep=no
    [ "$spec" = "${SSH_PORT}/tcp" ] && keep=yes
    for allowed in "${PUBLIC[@]}"; do [ "$spec" = "$allowed" ] && keep=yes; done
    if [ $keep = no ]; then fix "removing unexpected allow rule $spec"; ufw delete allow "$spec" >/dev/null || true; fi
done < <(ufw status | sed 's/ (v6)//' | awk '$2=="ALLOW" && $3=="Anywhere" {print $1}' | sort -u)

# ---- DOCKER-USER (published container ports) ----------------------------------------------
if iptables -nL DOCKER-USER >/dev/null 2>&1; then
    want=$(mktemp); have=$(mktemp)
    trap 'rm -f "$want" "$have"' EXIT
    ext_if=$(ip route show default | awk '{print $5; exit}')
    {
        echo "-A DOCKER-USER -m conntrack --ctstate RELATED,ESTABLISHED -j RETURN"
        echo "-A DOCKER-USER ! -i ${ext_if} -j RETURN"
        for spec in "${PUBLIC[@]}"; do
            proto=${spec#*/}; port=${spec%/*}
            # Published ports are matched after DNAT, on the original destination port.
            echo "-A DOCKER-USER -i ${ext_if} -p ${proto} -m conntrack --ctorigdstport ${port} --ctdir ORIGINAL -j RETURN"
        done
        echo "-A DOCKER-USER -i ${ext_if} -m conntrack --ctstate NEW -j DROP"
        echo "-A DOCKER-USER -j RETURN"
    } > "$want"
    iptables -S DOCKER-USER | grep '^-A' > "$have" || true
    if ! diff -q "$want" "$have" >/dev/null; then
        fix "DOCKER-USER chain differed from the allow list; rebuilding"
        iptables -F DOCKER-USER
        while read -r rule; do
            read -ra args <<<"$rule"
            iptables "${args[@]}"
        done < "$want"
    fi
else
    note "DOCKER-USER chain not present (Docker not running yet); host rules enforced only"
fi

if [ $CHANGES -eq 0 ]; then note "allow list verified; no changes"; else note "allow list re-asserted with $CHANGES correction(s)"; fi
