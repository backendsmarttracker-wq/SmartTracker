#!/usr/bin/env bash
# Apply only the reviewed recorder port flag and guard; do not enable unrelated systemd timers.
set -Eeuo pipefail
[[ $(id -u) -eq 0 ]] || { echo 'run as root' >&2; exit 1; }
case "${1:-}" in
    --enable) recorder_flag=VIDEO_RECORDER_ENABLED; recorder_enabled=true;;
    --disable) recorder_flag=VIDEO_RECORDER_ENABLED; recorder_enabled=false;;
    --enable-live) recorder_flag=VIDEO_LIVE_ENABLED; recorder_enabled=true;;
    --disable-live) recorder_flag=VIDEO_LIVE_ENABLED; recorder_enabled=false;;
    *) echo 'usage: configure-recorder-ports.sh --enable|--disable|--enable-live|--disable-live' >&2; exit 2;;
esac
[[ $# -eq 1 ]] || exit 2
host_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
exec 9>/run/lock/smarttracker-recorder-firewall.lock
flock -n 9 || { echo 'another recorder firewall update is running' >&2; exit 1; }
python3 - "$recorder_flag" "$recorder_enabled" <<'PY'
import os,sys,tempfile
from pathlib import Path
path=Path('/etc/smarttracker/firewall.env')
if not path.is_file() or path.is_symlink() or path.stat().st_uid!=0:raise SystemExit('expected an existing root-owned firewall configuration')
flag,enabled=sys.argv[1:]
existing=path.read_text().splitlines()
if flag=='VIDEO_LIVE_ENABLED' and enabled=='true' and 'VIDEO_RECORDER_ENABLED=true' not in existing:raise SystemExit('enable native recorder control before live media')
removed={flag}
if flag=='VIDEO_RECORDER_ENABLED' and enabled=='false':removed.add('VIDEO_LIVE_ENABLED')
lines=[line for line in existing if line.split('=',1)[0] not in removed]
lines.append(flag+'='+enabled)
if len(removed)>1:lines.append('VIDEO_LIVE_ENABLED=false')
descriptor,name=tempfile.mkstemp(prefix='.recorder-firewall-',dir=str(path.parent))
try:
    os.fchmod(descriptor,0o600);os.fchown(descriptor,0,0)
    with os.fdopen(descriptor,'w') as stream:stream.write('\n'.join(lines)+'\n');stream.flush();os.fsync(stream.fileno())
    os.replace(name,path)
finally:
    if os.path.exists(name):os.unlink(name)
PY
install -m 0755 "$host_dir/firewall-guard.sh" /usr/local/sbin/smarttracker-firewall-guard
/usr/local/sbin/smarttracker-firewall-guard
