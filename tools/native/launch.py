#!/usr/bin/env python3
"""Run the packaged visual fixture with local Linux launcher libraries in a disposable world."""
import json, pathlib, shutil, subprocess, sys, time, uuid, os, re
ROOT = pathlib.Path(__file__).resolve().parents[2]
HERE = ROOT/'build/native-review'
(HERE/'captures/screenshots').mkdir(parents=True,exist_ok=True)
props = dict(line.split('=',1) for line in (ROOT/'gradle.properties').read_text().splitlines() if '=' in line and not line.startswith('#'))
version = os.getenv('SHOWCASE_VERSION',props['mod_version'])
mc = props['minecraft_version']
neo = mc == '1.21.1'
loader = 'neoforge-'+props['neo_version'] if neo else 'forge-'+props['forge_version']
INSTALL = pathlib.Path(os.getenv('MCAKINGDOMS_MC_INSTALL', pathlib.Path.home()/'Documents/curseforge/minecraft/Install'))
XVFB = os.environ.get('XVFB','Xvfb')
suffix = '-standalone' if 'standalone' in sys.argv else ''
MODS = [ROOT / f'build/libs/mcakingdoms-{version}{suffix}.jar', HERE/'jars/mcakingdoms-showcase.jar']
if 'plain' not in sys.argv:
    MODS.append(pathlib.Path(os.environ['MCA_JAR']))
    if not neo: MODS.append(pathlib.Path(os.environ['ARCHITECTURY_JAR']))

def allowed(rules):
    answer=not rules
    for rule in rules or []:
        os=rule.get('os',{})
        matches=(os.get('name','linux')=='linux' and os.get('arch','amd64') in ('amd64','x86_64') and not rule.get('features'))
        if matches: answer=rule['action']=='allow'
    return answer

def expand(arguments, values):
    result = []
    for argument in arguments:
        if isinstance(argument, dict):
            if not allowed(argument.get('rules')):
                continue
            argument = argument['value']
        for value in argument if isinstance(argument, list) else [argument]:
            value = re.sub(r'\$\{([^}]+)\}', lambda match: values[match[1]], value)
            if value.startswith('-DignoreList='):
                value += f',{mc}.jar'
            result.append(value)
    return result


work = HERE / ('client'+suffix+('-plain' if 'plain' in sys.argv else ''))
if 'legacy' in sys.argv: work = HERE / 'client-legacy'

(work / 'mods').mkdir(parents=True, exist_ok=True); (work / 'natives').mkdir(exist_ok=True)
(work/'config').mkdir(exist_ok=True)
config=work/'config/mca.json'
settings = json.loads(config.read_text()) if config.exists() else {}
settings['launchIntoDestiny'] = False
config.write_text(json.dumps(settings))
for old in (work/'mods').glob('*.jar'):
    if old.is_symlink(): old.unlink()
    elif old.name not in [jar.name for jar in MODS]: raise SystemExit(f'Unexpected fixture JAR {old}')
for jar in MODS: shutil.copy2(jar,work/'mods'/jar.name)
if not (work / 'options.txt').exists():
    (work / 'options.txt').write_text('onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:3\nrenderDistance:10\nsimulationDistance:6\ntutorialStep:none\nskipMultiplayerWarning:true\njoinedFirstServer:true\nsoundCategory_master:0.0\n')
vanilla = json.loads((INSTALL / f'versions/{mc}/{mc}.json').read_text())
forge = json.loads((INSTALL / f'versions/{loader}/{loader}.json').read_text())
libraries = {}
for library in vanilla['libraries'] + forge['libraries']:
    if allowed(library.get('rules')):
        pieces = library['name'].split(':')
        libraries[':'.join(pieces[:2]) + (':' + pieces[3] if len(pieces) > 3 else '')] = library
classpath = [str(INSTALL / 'libraries' / l['downloads']['artifact']['path']) for l in libraries.values() if l.get('downloads', {}).get('artifact')]
classpath.append(str(INSTALL / f'versions/{mc}/{mc}.jar'))
values = {
    'auth_player_name': 'Steward', 'version_name': loader, 'game_directory': str(work),
    'assets_root': str(INSTALL / 'assets'), 'assets_index_name': vanilla['assetIndex']['id'],
    'auth_uuid': uuid.uuid3(uuid.NAMESPACE_DNS, 'OfflinePlayer:Steward').hex, 'auth_access_token': '0', 'clientid': '',
    'auth_xuid': '', 'user_type': 'legacy', 'version_type': 'release', 'natives_directory': str(work / 'natives'),
    'launcher_name': 'KingdomsShowcase', 'launcher_version': '1', 'classpath': ':'.join(classpath),
    'classpath_separator': ':', 'library_directory': str(INSTALL / 'libraries'),
}
command = ['java', '-Xmx6G', f'-Dshowcase.root={HERE}', f'-Dshowcase.world={work / "fixture.txt"}',
           *expand(vanilla['arguments']['jvm'] + forge['arguments']['jvm'], values), forge['mainClass'],
           *expand(vanilla['arguments']['game'] + forge['arguments']['game'], values), '--width', '1920', '--height', '1080']
env = os.environ.copy(); env.update(DISPLAY=f':{200+os.getpid()%15000}')
with open(HERE / 'xvfb.log', 'w') as xl, open(HERE / 'client.log', 'w') as cl:
    x = subprocess.Popen([XVFB, env['DISPLAY'], '-screen', '0', '1920x1080x24', '+extension', 'GLX', '-nolisten', 'tcp', '-ac'], stdout=xl, stderr=xl)
    try:
        time.sleep(1.5)
        if x.poll() is not None: raise SystemExit("Xvfb failed")
        code = subprocess.run(command, cwd=work, env=env, stdout=cl, stderr=subprocess.STDOUT).returncode
    finally:
        x.terminate(); x.wait(timeout=15)
raise SystemExit(code)
