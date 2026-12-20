"""Check the two packaged-client logs, including automatic proximity redeployment."""
from pathlib import Path
import re
import sys

def read(name):
    text = Path(name).read_text()
    assert 'AssertionError' not in text and 'Cannot resolve service person' not in text, name
    return text

def person(log, phase, name):
    line = next(x for x in log.splitlines() if x.startswith(f'MUSTER {phase} {name} '))
    assert 'Optional[ADULT]' in line and 'deceased=false' in line and 'inventory=7 ' in line and 'emerald' in line
    assert 'duty={}' in line
    return line.split()[3], frozenset(re.findall(r'[a-f0-9-]{36}', line)), line.split('inventory=')[1]

def company(log):
    rows = re.findall(r'Native duty type=(mca:(?:fe)?male_villager) uuid=(\S+) soldier=(\S+) company=(\S+) epoch=(\d+)',log)
    epoch = min(int(row[-1]) for row in rows)
    active = [r[:-1] for r in rows if int(r[-1]) == epoch]
    assert len(active) == len({r[1] for r in active}) == len({r[2] for r in active}) == 9
    assert len({r[3] for r in active}) == 1
    return set(active)

start,resume=map(read,sys.argv[1:])
for name in ('Adela','Cora'):
    assert person(start,'start',name) == person(resume,'after',name)
    print('PASS',name,person(start,'start',name)[0],'family UUIDs and inventory')
assert 'MUSTER tier=2 promote' in start and 'MUSTER tier=3 inspect' in start and 'MUSTER tier=3 pose0' in resume
assert 'MUSTER wound=RECOVERING' in resume and 'MUSTER released=true' in resume
assert company(start)==company(resume)
assert person(start,'start','Adela')[0] in {r[1] for r in company(start)}
assert person(start,'start','Cora')[0] not in {r[1] for r in company(start)}
print('PASS nine unchanged entity types, UUIDs, roster IDs and company IDs across recall')
print('PASS tier change, restart, wound and dismissal')
