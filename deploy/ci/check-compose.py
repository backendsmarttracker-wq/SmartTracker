"""CI only: structural policy checks on the rendered production compose file."""
import json
import sys

config = json.load(open(sys.argv[1], encoding='utf-8'))
services = config['services']
errors = []
LOOPBACK_ONLY = {'8080', '8082', '3000', '5432', '6379', '1883'}

backend_env = services['backend'].get('environment', {})
if any(name.startswith('TRACKPRO_DB_MIGRATION') for name in backend_env):
    errors.append('backend receives migration credentials')
if backend_env.get('TRACKPRO_FLYWAY_AT_STARTUP') != 'false':
    errors.append('backend must not migrate at startup')

for name, service in services.items():
    if 'mem_limit' not in service:
        errors.append(f'{name}: no mem_limit')
    if name not in ('migrate',) and not service.get('restart'):
        errors.append(f'{name}: no restart policy')
    if 'build' in service:
        errors.append(f'{name}: builds on the server')
    if service.get('logging', {}).get('driver') != 'json-file':
        errors.append(f'{name}: json-file log rotation missing')
    for port in service.get('ports', []):
        target = str(port.get('target'))
        host_ip = port.get('host_ip', '')
        if target in LOOPBACK_ONLY and host_ip != '127.0.0.1':
            errors.append(f'{name}: internal port {target} published beyond loopback')

for name in ('postgres', 'redis'):
    if services[name].get('ports'):
        errors.append(f'{name}: must not publish ports')
    if set(services[name].get('networks', {})) != {'data'}:
        errors.append(f'{name}: must be on the internal data network only')
if not config['networks']['data'].get('internal'):
    errors.append('data network must be internal')

if errors:
    print('\n'.join(errors), file=sys.stderr)
    sys.exit(1)
print(f'compose policy OK for {len(services)} services')
