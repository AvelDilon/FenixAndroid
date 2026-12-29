"""Update the bundled copy from a local checkout of FenixWin."""
from pathlib import Path
import json, re, sys
root = Path(__file__).resolve().parent
desktop = Path(sys.argv[1]) if len(sys.argv)>1 else root.parent/'Диагностика-Fenix52'
data = (desktop/'profiles/B5252S-92.json').read_bytes()
profile = json.loads(data)
catalog = (desktop/'src/FaultCatalog.cs').read_text(encoding='utf-8-sig')
names = dict(re.findall(r'new FaultInfo\((\d+),\s*"([^"]+)"',catalog))
if profile['frame_length'] != 92 or not all(str(x['code']) in names for x in profile['dtc']):
    raise ValueError('Incompatible byte profile or fault catalog')
assets = root/'app/src/main/assets'
(assets/'B5252S-92.json').write_bytes(data)
(assets/'faults.json').write_bytes(json.dumps(names,indent=2,ensure_ascii=False).encode())
print(profile['id'],profile['revision'],len(names))
# Extract display text and module-specific byte tables from the Windows source.
catalog_details={}
for k,args in re.findall(r'new FaultInfo\((\d+),(.+?)\)\);',catalog):
    fields=re.findall(r'"((?:\\.|[^"\\])*)"',args)
    if len(fields)!=8: raise ValueError(k)
    catalog_details[k]=[s.replace(chr(8211),'-').replace(chr(8212),'-') for s in fields]
if catalog_details.keys()!=names.keys(): raise ValueError("Missing descriptions")
mappings={}
for line in (desktop/'src/D3Offline.cs').read_text(encoding='utf-8-sig').splitlines():
    for module in ('abs','srs'):
        if ' '+module+'=new Dictionary' in line:
            mappings[module]=dict(re.findall(r'\{(\d+),(\d+)\}',line))
assert len(mappings['abs'])==35 and len(mappings['srs'])==19
(assets/'catalog.json').write_bytes(json.dumps(dict(engine=catalog_details,**mappings),ensure_ascii=False,indent=2).encode())
