"""CI only: turns env.example into a dummy env file (no secrets) for `docker compose config`."""
import re
import sys

FIXED = {
    'GHCR_REPOSITORY': 'example/smarttracker',
    'IMAGE_TAG': '0' * 40,
    'APP_DOMAIN': 'app.example.test',
    'API_DOMAIN': 'api.example.test',
    'DEVICE_HOSTNAME': 'gps.example.test',
    'TRACKPRO_ALLOWED_ORIGINS': 'https://app.example.test',
    'WEB_ALLOWED_ORIGINS': 'https://app.example.test',
}

source, target = sys.argv[1], sys.argv[2]
lines = []
for raw in open(source, encoding='utf-8'):
    match = re.match(r'^([A-Z0-9_]+)=(.*)$', raw.strip())
    if not match:
        continue
    name, value = match.groups()
    lines.append(f"{name}={FIXED.get(name, value or 'ci-dummy-' + name.lower())}")
open(target, 'w', encoding='utf-8').write('\n'.join(lines) + '\n')
print(f'wrote {len(lines)} dummy variables')
