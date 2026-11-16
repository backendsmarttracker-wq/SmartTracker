"""CI-only gate: a green build must not conceal skipped database acceptance tests."""
from pathlib import Path
import json
import xml.etree.ElementTree as ET

reports=Path('target/surefire-reports')
summary=[]
for name in ['PostgresSecurityMigrationTest','PostgisContainerSecurityTest','MigrationBackedSchemaTest']:
    path=reports/('TEST-com.trackpro.security.'+name+'.xml')
    if not path.is_file():raise SystemExit('Missing required database verification: '+name)
    data=ET.parse(path).getroot().attrib
    counts={key:int(data.get(key,0)) for key in ['tests','errors','failures','skipped']}
    if counts['tests']<1 or any(counts[key] for key in ['errors','failures','skipped']):
        raise SystemExit('Database verification did not run successfully: '+name)
    summary.append({'check':name,**counts})
Path('target/database-verification-summary.json').write_text(json.dumps(summary,indent=2)+'\n',encoding='utf-8')
print('Required PostgreSQL migration, ORM schema validation and PostGIS privilege checks ran successfully; none skipped.')
