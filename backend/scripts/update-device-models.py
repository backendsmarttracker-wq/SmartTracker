"""Refresh the public hardware catalogue from the upstream supported-device table."""
from html.parser import HTMLParser
from pathlib import Path
import json
import re
from urllib.request import Request, urlopen

SOURCE = 'https://www.traccar.org/devices/'

class Table(HTMLParser):
    def __init__(self):
        super().__init__(); self.rows=[]; self.row=[]; self.cell=None
    def handle_starttag(self, tag, attrs):
        if tag=='tr': self.row=[]
        if tag=='td': self.cell=[]
    def handle_data(self, text):
        if self.cell is not None: self.cell.append(text)
    def handle_endtag(self, tag):
        if tag=='td' and self.cell is not None:
            self.row.append(' '.join(''.join(self.cell).split())); self.cell=None
        if tag=='tr' and len(self.row)>=3: self.rows.append(self.row)

def main():
    table=Table(); table.feed(urlopen(Request(SOURCE, headers={'User-Agent':'SmartTracker catalogue refresh'}),timeout=30).read().decode())
    rows={}
    for name, protocol, port, *extra in table.rows:
        if not re.fullmatch(r'[a-z][a-z0-9]{1,23}',protocol) or not port.isdigit(): continue
        name=name.replace('RECOMMENDED','').strip()
        if not name or len(name)>128: continue
        model=re.sub(r'^(Teltonika|Queclink|Concox|Jimi IoT|Coban|Ruptela|Suntech|TopFlyTech)\s+','',name,flags=re.I)
        rows[(name,protocol)]={'name':name,'model':model,'protocol':protocol,'port':int(port)}
    if len(rows)<1000: raise SystemExit('Unexpectedly small catalogue; refusing to replace the current data')
    out=Path(__file__).resolve().parents[1]/'src/main/resources/device-models.json'
    out.write_text(json.dumps({'source':SOURCE,'models':sorted(rows.values(),key=lambda row:row['name'].casefold())},ensure_ascii=False,separators=(',',':'))+'\n',encoding='utf-8')
    print(f'Updated {len(rows)} public model/protocol mappings')

if __name__=='__main__': main()
