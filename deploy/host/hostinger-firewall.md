# Hostinger VPS firewall (provider panel)

The provider firewall is a second layer in front of UFW and `firewall-guard.sh`. Configure it with the
**same** rules so a host misconfiguration cannot expose a port, and so that an unreachable port is
easy to diagnose. In hPanel: VPS → *Security* → *Firewall* → create a rule set, then attach it to the VPS.
Rules are evaluated in order; finish with a drop-all rule.

| # | Action | Protocol | Port | Source | Purpose |
|---|--------|----------|------|--------|---------|
| 1 | Accept | TCP | `<SSH_PORT>` | each `ADMIN_ALLOW_IPS` CIDR (or Any) | administration SSH |
| 2 | Accept | TCP | 80 | Any | ACME HTTP-01 + redirect to HTTPS |
| 3 | Accept | TCP | 443 | Any | `app.` and `api.` hosts |
| 4 | Accept | TCP | 5023 | Any | GT06-family devices (API native ingest) |
| 5 | Accept | TCP | 5027 | Any | Teltonika devices (API native ingest) |
| 6 | Accept | TCP | 5015 | Any | JT/T808 devices (gateway) |
| 7 | Accept | TCP | 5263 | Any | JT/T1078 video (gateway) |
| 8 | Accept (optional) | TCP | 5016-5018 | Any | MettaX adapter (only with `METTAX_PORTS_ENABLED=true`) |
| 9 | Accept (optional) | TCP | 5270-5289 | Any | MettaX intercom sessions (same flag) |
| 10 | Accept (optional) | TCP | 8883 | Any | MQTT over TLS (only with the `mqtt` profile) |
| 11 | Accept (optional) | TCP/UDP | per model | Any | extra gateway ports (`TRACCAR_EXTRA_PORTS`) |
| 12 | Drop | Any | Any | Any | everything else |

Never open: 22 (after the SSH port moves), 3000, 5432, 6379, 1883, 8080, 8082. These are either
unpublished or bound to 127.0.0.1; reach 8082 (gateway admin) only through an SSH tunnel:
`ssh -p <SSH_PORT> -L 8082:127.0.0.1:8082 <ADMIN_USER>@<host>`.

Order of operations when moving SSH: add rule 1 for the new port in the panel **and** UFW (harden.sh does
UFW first), confirm a login on the new port, then remove any port-22 rule.

Keep the panel's rule set and `/etc/smarttracker/firewall.env` in sync whenever a device model is added
(RUNBOOKS.md, "Adding a device model"). The panel cannot be managed from this repository; record each change
in the operations log.
