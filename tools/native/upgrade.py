"""Run in a disposable checkout with both full JARs, showcaseJar and MCA installed."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys

root = Path('build/native-review')
root.mkdir(parents=True, exist_ok=True)
control = root / 'control.json'
client = root / 'client-legacy'
fixture = client / 'fixture.txt'
if fixture.exists():
    raise SystemExit('Archive the previous build/native-review/client-legacy directory first')
launcher = [sys.executable, 'tools/native/launch.py', 'legacy']
# Use the same fixture bridge and commands in both releases. Avoid touching the photo set.
subprocess.run([sys.executable, 'tools/native/life.py'], check=True)
steps = json.loads(control.read_text())
steps = [step for step in steps if step.get('duty') in (None, 'start', 'lease', 'promote')]
for step in steps:
    step.pop('shot', None)
control.write_text(json.dumps(steps))
subprocess.run(launcher, check=True, env=dict(os.environ, SHOWCASE_VERSION='0.5.2'))
shutil.copyfile(root / 'client.log', root / 'legacy.log')
if 'MUSTER deployed=9' not in (root / 'legacy.log').read_text():
    raise SystemExit('The legacy roster failed to deploy')
source = client / 'saves' / fixture.read_text().strip()
copy = source.with_name('Upgrade-' + source.name)
shutil.copytree(source, copy)
fixture.write_text(copy.name)
(client / 'mods').rename(client / 'mods-0.5.2')
control.write_text(json.dumps([dict(delay=155), dict(duty='recall', delay=80),
                              dict(duty='again', delay=80), dict(duty='inspect', delay=30), dict(stop=True)]))
subprocess.run(launcher, check=True)
shutil.copyfile(root / 'client.log', root / 'upgraded.log')
subprocess.run([sys.executable, 'tools/native/check_upgrade.py', source, copy, root / 'upgraded.log'], check=True)
