"""Compare two disposable showcase saves before and after a live handoff upgrade."""
import gzip
import json
from pathlib import Path
import sys


def read(save):
    # The fixture contains ASCII IDs and names. Only decode its JSON payload.
    raw = gzip.open(Path(save) / 'data/mcakingdoms_warfare_state.dat').read()
    return json.JSONDecoder().raw_decode(raw[raw.index(b'{'):].decode(errors='replace'))[0]


old, new = map(read, sys.argv[1:3])
assert 'servicePeople' not in old
assert old['soldiers'].keys() == new['soldiers'].keys()
assert old['companies'].keys() == new['companies'].keys()
fields = ('companyId', 'callSign', 'roleId', 'tier', 'source', 'linkedResidentUuid',
          'experiencePoints', 'healthRatio', 'homeSettlementId', 'equipmentCustody')
for sid, soldier in old['soldiers'].items():
    for field in fields:
        assert soldier.get(field) == new['soldiers'][sid].get(field), (sid, field)
live = {sid for sid, s in old['soldiers'].items() if s['representation'] == 'LIVE'}
assert len(live) == 9
print('PASS', len(old['soldiers']), 'unchanged roster IDs and service fields including', len(live), 'legacy live soldiers')
assert all(new['soldiers'][sid]['representation'] == 'LIVE' for sid in live)
people = new['servicePeople']
assert set(people) == {sid for sid in live if old['soldiers'][sid]['source'] == 'PROFESSIONAL_POOL'}
assert len({p['uuid'] for p in people.values()}) == len(people) == 8
assert len(old['residentLeases']) == 1 and old['residentLeases'] == new['residentLeases']
print('PASS eight unique professionals and one unchanged resident lease')

if len(sys.argv) == 4:
    import re
    text = Path(sys.argv[3]).read_text()
    rows = re.findall(r'Native duty type=(mca:(?:fe)?male_villager) uuid=(\S+) soldier=(\S+) company=(\S+) epoch=(\d+)', text)
    epochs = sorted({r[-1] for r in rows}, key=int)
    expected = {sid: (people[sid]['uuid'] if sid in people else new['soldiers'][sid]['linkedResidentUuid'],
                      new['soldiers'][sid]['companyId']) for sid in live}
    assert epochs and len({uuid for uuid, _ in expected.values()}) == 9
    for epoch in epochs:
        deployed = [r for r in rows if r[-1] == epoch]
        assert len(deployed) == 9
        assert {sid: (uuid, company) for _, uuid, sid, company, _ in deployed} == expected
        assert {r[:-1] for r in deployed} == {r[:-1] for r in rows if r[-1] == epochs[0]}
    print('PASS all nine MCA UUIDs and company links at epochs', ', '.join(epochs))
