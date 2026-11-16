#!/usr/bin/env bash
# Idempotent baseline hardening for the Smart Tracker VPS (Ubuntu 24.04 LTS minimal).
#
#   sudo SSH_PORT=<port> ADMIN_USER=<named sudo user> ADMIN_ALLOW_IPS="<cidr> <cidr>" ./harden.sh
#   sudo SSH_PORT=... ADMIN_USER=... ADMIN_ALLOW_IPS=... ./harden.sh --check   # report only, change nothing
#
# ADMIN_ALLOW_IPS may be "any" to allow SSH from anywhere (fail2ban still applies).
# Safety order: the firewall rule for the new SSH port is added BEFORE sshd is changed, the sshd
# configuration is validated with `sshd -t` before reload, and sshd is reloaded (not restarted) so
# the current session survives. Keep this session open and test a second login before closing it.
set -Eeuo pipefail

CHECK=no
[ "${1:-}" = "--check" ] && CHECK=yes
: "${SSH_PORT:?set SSH_PORT (e.g. a high unused port)}"
: "${ADMIN_USER:?set ADMIN_USER (named sudo account with an installed SSH key)}"
: "${ADMIN_ALLOW_IPS:?set ADMIN_ALLOW_IPS to space-separated CIDRs or the word any}"
SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
DRIFT=0

log() { printf '[harden] %s\n' "$*"; }
drift() { DRIFT=1; log "DRIFT: $*"; }
run() { if [ "$CHECK" = yes ]; then log "would run: $*"; else "$@"; fi; }

# Writes a file only when its content differs. Returns 0 if changed (or would change).
put_file() {
    local path=$1 mode=$2 content
    content=$(cat)
    if [ -f "$path" ] && [ "$(cat "$path")" = "$content" ]; then return 1; fi
    drift "$path differs from baseline"
    if [ "$CHECK" = no ]; then
        install -d -m 0755 "$(dirname "$path")"
        printf '%s\n' "$content" > "$path.tmp" && chmod "$mode" "$path.tmp" && mv "$path.tmp" "$path"
    fi
    return 0
}

[ "$(id -u)" -eq 0 ] || { echo "run as root" >&2; exit 1; }
[[ "$SSH_PORT" =~ ^[0-9]+$ ]] && [ "$SSH_PORT" -ge 1024 ] && [ "$SSH_PORT" -le 65535 ] || { echo "SSH_PORT must be 1024-65535" >&2; exit 1; }
id "$ADMIN_USER" >/dev/null 2>&1 || { echo "ADMIN_USER $ADMIN_USER does not exist" >&2; exit 1; }
[ -s "$(getent passwd "$ADMIN_USER" | cut -d: -f6)/.ssh/authorized_keys" ] || { echo "$ADMIN_USER has no authorized_keys; refusing to disable passwords" >&2; exit 1; }
id -nG "$ADMIN_USER" | grep -qw sudo || { echo "$ADMIN_USER is not in the sudo group" >&2; exit 1; }
case "$SSH_PORT" in 80|443|5015|5023|5027|5263|8883) echo "SSH_PORT collides with a service port" >&2; exit 1;; esac

export DEBIAN_FRONTEND=noninteractive

# 1. Packages
PKGS=(ufw fail2ban unattended-upgrades chrony curl ca-certificates jq rsync conntrack rclone)
missing=()
for p in "${PKGS[@]}"; do dpkg -s "$p" >/dev/null 2>&1 || missing+=("$p"); done
if [ ${#missing[@]} -gt 0 ]; then drift "missing packages: ${missing[*]}"; run apt-get update -q; run apt-get install -y -q "${missing[@]}"; fi
for p in apache2 vsftpd proftpd-basic pure-ftpd cockpit cockpit-ws telnetd rsh-server; do
    if dpkg -s "$p" >/dev/null 2>&1; then drift "unneeded service package $p installed"; run apt-get purge -y -q "$p"; fi
done

# 2. Firewall: new SSH port FIRST, before sshd changes. Full policy is owned by firewall-guard.
if ! ufw status | grep -qE "^${SSH_PORT}/tcp"; then
    drift "ufw has no rule for SSH port $SSH_PORT"
    if [ "$ADMIN_ALLOW_IPS" = any ]; then run ufw allow "${SSH_PORT}/tcp" comment 'ssh'
    else for ip in $ADMIN_ALLOW_IPS; do run ufw allow from "$ip" to any port "$SSH_PORT" proto tcp comment 'ssh'; done; fi
fi
if ! ufw status | grep -q "Status: active"; then
    drift "ufw inactive"
    run ufw default deny incoming; run ufw default allow outgoing; run ufw --force enable
fi

# 3. sshd drop-in, validated before reload; current session is kept.
if put_file /etc/ssh/sshd_config.d/10-smarttracker.conf 0644 <<EOF
# Managed by deploy/host/harden.sh
Port ${SSH_PORT}
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin no
PubkeyAuthentication yes
AuthenticationMethods publickey
MaxAuthTries 4
MaxSessions 4
LoginGraceTime 30
ClientAliveInterval 300
ClientAliveCountMax 2
X11Forwarding no
AllowAgentForwarding no
AllowTcpForwarding local
PermitTunnel no
AllowUsers ${ADMIN_USER}
EOF
then
    if [ "$CHECK" = no ]; then
        if ! sshd -t; then
            rm -f /etc/ssh/sshd_config.d/10-smarttracker.conf
            echo "sshd -t failed; drop-in removed, sshd untouched" >&2; exit 1
        fi
        # Ubuntu 24.04 uses socket activation; the listening port comes from ssh.socket.
        if systemctl is-enabled ssh.socket >/dev/null 2>&1; then
            put_file /etc/systemd/system/ssh.socket.d/10-smarttracker.conf 0644 <<EOF || true
[Socket]
ListenStream=
ListenStream=${SSH_PORT}
EOF
            systemctl daemon-reload
            systemctl restart ssh.socket
        fi
        systemctl reload ssh || systemctl reload sshd
        log "sshd now on port $SSH_PORT. Test a NEW login from another terminal before closing this one."
    fi
fi

# 4. fail2ban on the real SSH port
put_file /etc/fail2ban/jail.d/smarttracker.local 0644 <<EOF && run systemctl restart fail2ban || true
[DEFAULT]
bantime = 1h
findtime = 10m
maxretry = 5
backend = systemd
banaction = ufw

[sshd]
enabled = true
port = ${SSH_PORT}
mode = aggressive
EOF
run systemctl enable --now fail2ban

# 5. Automatic security updates (no automatic reboot; reboots are scheduled by the operator)
put_file /etc/apt/apt.conf.d/52smarttracker-unattended 0644 <<'EOF' || true
Unattended-Upgrade::Allowed-Origins { "${distro_id}:${distro_codename}-security"; "${distro_id}ESMApps:${distro_codename}-apps-security"; };
Unattended-Upgrade::Automatic-Reboot "false";
Unattended-Upgrade::Remove-Unused-Dependencies "true";
EOF
put_file /etc/apt/apt.conf.d/20auto-upgrades 0644 <<'EOF' || true
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
EOF

# 6. Kernel and limits
put_file /etc/sysctl.d/60-smarttracker.conf 0644 <<'EOF' && run sysctl --system >/dev/null || true
net.ipv4.tcp_syncookies = 1
net.ipv4.tcp_keepalive_time = 600
net.ipv4.tcp_keepalive_intvl = 60
net.ipv4.tcp_keepalive_probes = 5
net.core.somaxconn = 4096
net.ipv4.tcp_max_syn_backlog = 4096
net.ipv4.ip_local_port_range = 10240 65000
net.ipv4.conf.all.rp_filter = 1
net.ipv4.conf.default.rp_filter = 1
net.ipv4.conf.all.accept_redirects = 0
net.ipv4.conf.all.send_redirects = 0
net.ipv4.conf.all.accept_source_route = 0
net.ipv4.icmp_echo_ignore_broadcasts = 1
fs.file-max = 1048576
vm.swappiness = 10
vm.overcommit_memory = 1
kernel.kptr_restrict = 2
kernel.dmesg_restrict = 1
EOF
put_file /etc/security/limits.d/60-smarttracker.conf 0644 <<'EOF' || true
*    soft nofile 65536
*    hard nofile 65536
root soft nofile 65536
root hard nofile 65536
EOF

# 7. 2 GB swap
if ! swapon --show=NAME --noheadings | grep -q '^/swapfile$'; then
    drift "no /swapfile active"
    if [ "$CHECK" = no ]; then
        [ -f /swapfile ] || { fallocate -l 2G /swapfile; chmod 600 /swapfile; mkswap /swapfile >/dev/null; }
        swapon /swapfile
        grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
    fi
fi

# 8. Time: UTC + chrony
[ "$(timedatectl show -p Timezone --value)" = UTC ] || { drift "timezone is not UTC"; run timedatectl set-timezone UTC; }
run systemctl enable --now chrony
if systemctl is-enabled systemd-timesyncd >/dev/null 2>&1; then run systemctl disable --now systemd-timesyncd; fi

# 9. Lock unused accounts with login shells (system accounts get nologin)
while IFS=: read -r user _ uid _ _ _ shell; do
    [ "$uid" -ge 1000 ] || [ "$user" = root ] || continue
    [ "$user" = "$ADMIN_USER" ] && continue
    [ "$user" = nobody ] && continue
    case "$shell" in */nologin|*/false) continue;; esac
    if ! passwd -S "$user" | awk '{print $2}' | grep -q '^L'; then drift "account $user unlocked"; run usermod -L "$user"; fi
done < /etc/passwd
passwd -S root | awk '{print $2}' | grep -q '^L' || { drift "root password not locked"; run passwd -l root; }

# 10. Docker daemon logging defaults
put_file /etc/docker/daemon.json 0644 <<'EOF' && { [ "$CHECK" = yes ] || ! systemctl is-active --quiet docker || log "restart docker in a maintenance window to apply daemon.json"; } || true
{
  "log-driver": "json-file",
  "log-opts": { "max-size": "10m", "max-file": "5" },
  "live-restore": true,
  "userland-proxy": false,
  "no-new-privileges": true
}
EOF

# 11. Firewall guard (owns the complete allow list, DOCKER-USER included)
if [ "$CHECK" = no ]; then
    install -m 0755 "$SCRIPT_DIR/firewall-guard.sh" /usr/local/sbin/smarttracker-firewall-guard
    install -m 0644 "$SCRIPT_DIR/systemd/smarttracker-firewall-guard.service" /etc/systemd/system/
    install -m 0644 "$SCRIPT_DIR/systemd/smarttracker-firewall-guard.timer" /etc/systemd/system/
    [ -f /etc/smarttracker/firewall.env ] || { install -d -m 0750 /etc/smarttracker; printf 'SSH_PORT=%s\nADMIN_ALLOW_IPS="%s"\n' "$SSH_PORT" "$ADMIN_ALLOW_IPS" > /etc/smarttracker/firewall.env; chmod 600 /etc/smarttracker/firewall.env; }
    systemctl daemon-reload
    systemctl enable --now smarttracker-firewall-guard.timer
    systemctl start smarttracker-firewall-guard.service
fi

if [ "$CHECK" = yes ]; then
    [ $DRIFT -eq 0 ] && log "baseline OK" || { log "baseline drift found"; exit 2; }
else
    log "done. Keep this session open until a fresh login on port $SSH_PORT as $ADMIN_USER succeeds."
fi
