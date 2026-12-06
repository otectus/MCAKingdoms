#!/usr/bin/env python3
"""MCA: Kingdoms server benchmark driver (0.4.1).

Prepares benchmark saves and runs scenarios on a packaged Forge dedicated server, comparing Kingdoms builds on restored
copies of the same save with everything else pinned (JVM flags, heap, CPU set, server.properties, configs, seed, bot
routes and timing). Results: per-tick CSV and per-window JSON from the harness mod (tools/perf/bench), plus a summary.

  python3 tools/perf/bench.py prepare --jar build/libs/mcakingdoms-0.4.0.jar --out build/v041-perf/fixtures/f15 \
      --settlements 15 --residents 30 --background 4 --age 12000
  python3 tools/perf/bench.py run --jar <kingdoms jar> --fixture build/v041-perf/fixtures/f15 --scenario active \
      --out build/v041-perf/runs/active-f15-B-1 [--perf] [--spark normal|spikes] [--jfr]
  python3 tools/perf/bench.py summarize build/v041-perf/runs/*

Scenarios: idle, active, travel, newterrain, mobs, poiwave, coldstart, soak. Every run starts a fresh copy of the
fixture's world. The server JVM is pinned to CPUs --cpus (default 0-11, the P-cores of the reference machine).
"""
import argparse, hashlib, json, os, pathlib, shutil, signal, statistics, subprocess, sys, time

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'tools/test'))
import environment  # noqa: E402

FORGE = '1.20.1-47.4.23'
HEAP = '4G'
SEED = '-4172144997902289642'
# ticks: warm-up, then equal windows; vanilla autosaves every 6000 ticks and one matched save-all per window are flagged
WARMUP, WINDOW, WINDOWS = 2400, 2400, 3
PROPERTIES = {
    'online-mode': 'false', 'server-ip': '127.0.0.1', 'server-port': '0', 'level-seed': SEED, 'level-type': 'minecraft:normal',
    'generate-structures': 'true', 'view-distance': '10', 'simulation-distance': '10', 'spawn-protection': '0',
    'max-tick-time': '-1', 'max-players': '20', 'sync-chunk-writes': 'true', 'enable-command-block': 'false', 'motd': 'kdbench',
    'difficulty': 'normal', 'spawn-monsters': 'true', 'spawn-animals': 'true', 'spawn-npcs': 'true', 'enable-rcon': 'false',
}


def sha(path):
    return hashlib.sha256(pathlib.Path(path).read_bytes()).hexdigest()


def server_dir(work, jar, extra_mods=()):
    if work.exists():
        raise SystemExit(f'Refusing to reuse {work}')
    work.mkdir(parents=True)
    (work / 'mods').mkdir()
    (work / 'libraries').symlink_to(ROOT / 'build/forge-server/libraries', target_is_directory=True)
    jars = [pathlib.Path(jar), ROOT / 'build/perf-artifacts/kdbench.jar', *map(pathlib.Path, extra_mods)]
    for j in jars:
        shutil.copy2(j, work / 'mods' / j.name)
    (work / 'artifacts.sha256').write_text(''.join(f'{sha(j)}  {j.name}\n' for j in jars))
    environment.eula(work)
    (work / 'server.properties').write_text(''.join(f'{k}={v}\n' for k, v in PROPERTIES.items()))
    return work


def launch(work, log, cpus, jvm_extra=(), stdin=False):
    java = environment.java()
    cmd = ['taskset', '-c', cpus, str(java), f'-Xms{HEAP}', f'-Xmx{HEAP}', '-XX:+UseG1GC', '-XX:+AlwaysPreTouch',
           '-Xlog:safepoint=info:file=safepoint.log:uptime,level,tags', '-Xlog:gc*=info:file=gc.log:uptime,level,tags',
           # no profile ever leaves the machine: spark's upload goes to a dead proxy and falls back to --save-to-file
           '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
           *jvm_extra, f'@libraries/net/minecraftforge/forge/{FORGE}/unix_args.txt', 'nogui']
    (work / 'command.txt').write_text(' '.join(cmd) + '\n')
    out = open(log, 'w')
    return subprocess.Popen(cmd, cwd=work, stdin=subprocess.PIPE if stdin else subprocess.DEVNULL, stdout=out, stderr=out, text=True)


def wait(proc, work, log, until, timeout):
    deadline = time.monotonic() + timeout
    while proc.poll() is None and time.monotonic() < deadline:
        if until():
            return True
        time.sleep(1)
    return until()


def stop(proc):
    if proc.poll() is None:
        proc.send_signal(signal.SIGTERM)
        try:
            proc.wait(timeout=120)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait(timeout=30)


def prepare(args):
    out = pathlib.Path(args.out).resolve()
    work = server_dir(out / 'server', args.jar, companions(args))
    proc = launch(work, out / 'prepare.log', args.cpus, stdin=True)
    try:
        if not wait(proc, work, None, lambda: 'Done (' in (out / 'prepare.log').read_text(errors='replace'), 600):
            raise SystemExit('server did not start')
        proc.stdin.write(f'kdbench fixture {args.settlements} {args.residents} {args.background} {args.age}\n')
        proc.stdin.flush()
        if not wait(proc, work, None, lambda: (work / 'kdbench-fixture.json').exists() and proc.poll() is not None, args.timeout):
            raise SystemExit('fixture did not finish; see ' + str(out / 'prepare.log'))
    finally:
        stop(proc)
    # The prepared save, the configs it ran with (pinned for every later run) and its description.
    shutil.copytree(work / 'world', out / 'world')
    shutil.copytree(work / 'config', out / 'config')
    shutil.copy2(work / 'kdbench-fixture.json', out / 'fixture.json')
    (out / 'fixture.sha256').write_text(f'{sha(args.jar)}  prepared with {pathlib.Path(args.jar).name}\n')
    shutil.rmtree(work / 'world')
    print(f'PASS fixture {out}')


def inflate(args):
    source, out = pathlib.Path(args.fixture).resolve(), pathlib.Path(args.out).resolve()
    work = server_dir(out / 'server', args.jar, companions(args))
    shutil.copytree(source / 'world', work / 'world')
    shutil.copytree(source / 'config', work / 'config')
    proc = launch(work, out / 'inflate.log', args.cpus, stdin=True)
    try:
        if not wait(proc, work, None, lambda: 'Done (' in (out / 'inflate.log').read_text(errors='replace'), 900):
            raise SystemExit('server did not start')
        if args.add_settlements:
            proc.stdin.write(f'kdbench addsettlements {args.add_settlements}\n')
            proc.stdin.flush()
            if not wait(proc, work, None, lambda: 'kdbench: added settlements' in (out / 'inflate.log').read_text(errors='replace'), 1800):
                raise SystemExit('settlements were not added; see ' + str(out / 'inflate.log'))
        proc.stdin.write(f'kdbench inflate {args.ledger} {args.news} {args.applied} {args.former} {args.edits}\n')
        proc.stdin.flush()
        if not wait(proc, work, None, lambda: 'kdbench: inflated' in (out / 'inflate.log').read_text(errors='replace'), 900):
            raise SystemExit('inflation did not finish; see ' + str(out / 'inflate.log'))
        proc.stdin.write('stop\n')
        proc.stdin.flush()
        proc.wait(timeout=600)
    finally:
        stop(proc)
    shutil.copytree(work / 'world', out / 'world')
    shutil.copytree(work / 'config', out / 'config')
    lines = (source / 'fixture.json').read_text().splitlines()
    summary = ' / '.join(l for l in (out / 'inflate.log').read_text().splitlines() if 'kdbench: inflated' in l or 'kdbench: added settlements' in l)
    (out / 'fixture.json').write_text(lines[0] + '\n' + lines[1] + '\n' + json.dumps({'inflatedFrom': str(source), 'result': summary}) + '\n')
    (out / 'fixture.sha256').write_text(f'{sha(args.jar)}  inflated with {pathlib.Path(args.jar).name}\n')
    shutil.rmtree(work / 'world')
    print(f'PASS inflated fixture {out}: {summary}')


def companions(args):
    folder = getattr(args, 'mods_dir', None)
    return sorted(str(p) for p in pathlib.Path(folder).glob('*.jar')) if folder else []


def fixture_info(fixture):
    lines = (pathlib.Path(fixture) / 'fixture.json').read_text().splitlines()
    return json.loads(lines[0]), json.loads(lines[1])


def scenario(name, fixture, label, quick=False):
    global WARMUP, WINDOW
    if quick:
        WARMUP, WINDOW = 600, 600
    _, layout = fixture_info(fixture) if fixture else ({}, {'centers': [], 'background': []})
    c = layout['centers']
    config = {'label': label, 'firstWindowTick': WARMUP, 'windowTicks': WINDOW, 'windows': WINDOWS, 'perf': True,
              'saveAllEvery': WINDOW, 'saveAllOffset': WARMUP + WINDOW // 2, 'setupTick': 100, 'setup': {'bots': []}}
    bots = config['setup']['bots']
    if name in ('active', 'travel', 'newterrain', 'mobs', 'poiwave', 'soak') and c:
        # A resident walking a loop through four settlements (crossing their borders), a resident standing in a second
        # settlement, and a third player moving slowly in the Nether.
        loop = [c[i] for i in (0, 1, min(5, len(c) - 1), min(4, len(c) - 1))] + [c[0]]
        bots.append({'name': 'kdbench_walker', 'dim': 'minecraft:overworld', 'route': loop, 'speed': 0.22, 'residence': c[0], 'op': True})
        bots.append({'name': 'kdbench_resident', 'dim': 'minecraft:overworld', 'route': [c[1], [c[1][0] + 12, c[1][1] + 4]],
                     'speed': 0.05, 'residence': c[1]})
        bots.append({'name': 'kdbench_nether', 'dim': 'minecraft:the_nether', 'route': [[0, 0], [160, 0], [160, 160], [0, 160], [0, 0]], 'speed': 0.1})
    if name == 'travel' and c:
        # Through the corridor pregenerated while the fixture aged (east of spawn), at about 20 blocks a second.
        bots[2] = {'name': 'kdbench_traveller', 'dim': 'minecraft:overworld', 'route': [c[0], [c[0][0] + 2300, c[0][1] + 240]], 'speed': 1.0, 'loop': True}
    if name == 'newterrain' and c:
        bots[2] = {'name': 'kdbench_explorer', 'dim': 'minecraft:overworld', 'route': [c[0], [c[0][0] - 20000, c[0][1] - 20000]], 'speed': 1.0, 'loop': False}
    if name == 'mobs' and c:
        config['setup']['pens'] = [{'dim': 'minecraft:overworld', 'x': c[1][0] + 48, 'z': c[1][1], 'count': 400, 'type': 'minecraft:cow'},
                                   {'dim': 'minecraft:overworld', 'x': c[0][0] + 48, 'z': c[0][1], 'count': 200, 'type': 'minecraft:zombie'}]
    if name == 'poiwave' and c:
        config['setup']['poiWaves'] = [{'from': 200, 'to': 100000, 'every': 40, 'x': c[2][0] + 26, 'z': c[2][1] - 20, 'count': 64}]
    if name == 'coldstart':
        config.update({'firstWindowTick': 1, 'windowTicks': 1200, 'windows': 3, 'saveAllEvery': 1200, 'saveAllOffset': 601})
    if name == 'soak':
        config.update({'windows': 36, 'windowTicks': 6000})  # three hours
    if not bots:
        config['setup'] = {}
    return config


def run(args):
    out = pathlib.Path(args.out).resolve()
    mods = ([args.spark] if args.spark_mode else []) + companions(args)
    work = server_dir(out, args.jar, mods)
    if args.fixture:
        shutil.copytree(pathlib.Path(args.fixture) / 'world', work / 'world')
        shutil.copytree(pathlib.Path(args.fixture) / 'config', work / 'config')
    global WARMUP, WINDOW, WINDOWS
    if args.window_ticks: WINDOW = args.window_ticks
    if args.warmup: WARMUP = args.warmup
    if args.windows: WINDOWS = args.windows
    config = scenario(args.scenario, args.fixture, out.name, args.quick)
    config['perf'] = args.perf
    if args.spark_mode:
        (work / 'config/spark').mkdir(parents=True, exist_ok=True)
        (work / 'config/spark/config.json').write_text(json.dumps({'backgroundProfiler': False}))
        flags = f'--timeout {args.spark_seconds} --save-to-file' + (' --only-ticks-over 50' if args.spark_mode == 'spikes' else '')
        config.setdefault('commands', []).append({'tick': config['firstWindowTick'], 'command': f'spark profiler start {flags}'})
    (work / 'kdbench.json').write_text(json.dumps(config, indent=1))
    jvm = (['-Dmcakingdoms.perf=true'] if args.perf else []) + (['-XX:FlightRecorderOptions=stackdepth=256'] if args.jfr else [])
    proc = launch(work, out / 'server.log', args.cpus, jvm)
    jfr_started = False
    started = time.monotonic()
    try:
        def ready():
            nonlocal jfr_started
            if args.jfr and not jfr_started and 'kdbench: window 0 started' in (out / 'server.log').read_text(errors='replace'):
                duration = int(config['windowTicks'] * config['windows'] / 20) + 30
                subprocess.run(['jcmd', str(proc.pid), 'JFR.start', 'settings=profile', f'filename={out / "recording.jfr"}', f'duration={duration}s'],
                               check=False, capture_output=True)
                jfr_started = True
            return (out / 'kdbench-results/done.txt').exists()
        ok = wait(proc, work, None, ready, args.timeout)
        proc.wait(timeout=300)
    finally:
        stop(proc)
    elapsed = time.monotonic() - started
    if args.spark_mode:
        for f in (work / 'config/spark').glob('**/*.sparkprofile'):
            shutil.copy2(f, out / f.name)
    if not args.keep_world and (work / 'world').exists():
        shutil.rmtree(work / 'world')
    done = (out / 'kdbench-results/done.txt').read_text() if (out / 'kdbench-results/done.txt').exists() else 'MISSING'
    (out / 'run.json').write_text(json.dumps({'jar': str(args.jar), 'jarSha256': sha(args.jar), 'fixture': str(args.fixture), 'scenario': args.scenario,
                                              'perf': args.perf, 'spark': args.spark_mode, 'jfr': args.jfr, 'cpus': args.cpus, 'heap': HEAP,
                                              'elapsedSeconds': round(elapsed), 'result': done.strip()}, indent=1))
    print(('PASS ' if done.startswith('PASS') else 'FAIL ') + str(out) + ' ' + done.strip())
    if done.startswith('PASS'):
        print(json.dumps(summarize_run(out)['all'], indent=None))


def percentile(values, q):
    if not values:
        return 0.0
    ordered = sorted(values)
    index = max(0, min(len(ordered) - 1, int(-(-q * len(ordered) // 1)) - 1))
    return ordered[index]


def stats(rows, key):
    values = [r[key] / 1e6 for r in rows if r[key] >= 0]
    if not values:
        return None
    return {'mean': round(statistics.fmean(values), 4), 'p50': round(percentile(values, .5), 4), 'p95': round(percentile(values, .95), 4),
            'p99': round(percentile(values, .99), 4), 'max': round(max(values), 4)}


def read_window(path):
    rows = []
    with open(path) as f:
        next(f)
        for line in f:
            t, w, v, k, p, fl = line.strip().split(',')
            rows.append({'tick': int(t), 'work': int(w), 'vanilla': int(v), 'kingdoms': int(k), 'period': int(p), 'flags': int(fl)})
    return rows


def summarize_run(out):
    out = pathlib.Path(out)
    windows = []
    for csv in sorted((out / 'kdbench-results').glob('window-*.csv'), key=lambda p: int(p.stem.split('-')[1])):
        rows = read_window(csv)
        steady = [r for r in rows if r['flags'] == 0]
        saves = [r for r in rows if r['flags'] != 0]
        periods = [r['period'] for r in rows if r['period'] > 0]
        meta = json.loads(csv.with_suffix('.json').read_text())
        start, end = meta['start'], meta['end']
        w = {'window': csv.stem, 'ticks': len(rows), 'tps': round(1e9 * len(periods) / sum(periods), 3) if periods else None,
             'over50': sum(1 for r in rows if r['work'] > 50e6), 'work': stats(steady, 'work'), 'vanilla': stats(steady, 'vanilla'),
             'kingdoms': stats(steady, 'kingdoms'), 'saves': [{'tick': r['tick'], 'flags': r['flags'], 'workMs': round(r['work'] / 1e6, 3),
                                                              'kingdomsMs': round(r['kingdoms'] / 1e6, 3) if r['kingdoms'] >= 0 else None} for r in saves],
             'gcCount': end['jvm']['gcCount'] - start['jvm']['gcCount'], 'gcMillis': end['jvm']['gcMillis'] - start['jvm']['gcMillis'],
             'oldGenAfterGcMB': round(end['jvm']['oldGenAfterLastGc'] / 2**20, 1),
             'swapIns': end['jvm'].get('pswpin', 0) - start['jvm'].get('pswpin', 0),
             'serverSwapMB': round(end['jvm'].get('vmSwapKb', 0) / 1024, 1),
             'ioFullStallMs': round((end['jvm'].get('ioFullStallMicros', 0) - start['jvm'].get('ioFullStallMicros', 0)) / 1000),
             'cpu0MHzEnd': round(end['jvm'].get('cpu0KHz', 0) / 1000)}
        for key in ('discoveryQueued', 'discoveryDelayed', 'discoveryPostponed', 'settlements'):
            if key in end:
                w[key] = end[key]
        if 'realm' in end and 'realm' in start:
            w['work_done'] = {k: end['realm'][k] - start['realm'][k] for k in ('cyclesDone', 'caravansDelivered', 'assessments', 'people', 'worldEdits', 'ledger', 'news', 'clock')}
            w['realm_end'] = end['realm']
        if isinstance(end.get('timing'), dict):
            w['timing_counters'] = end['timing'].get('counters')
            w['timing_writes'] = end['timing'].get('writes')
            secs = end['timing'].get('sections', {})
            w['timing_top'] = sorted(((k, round(v['nanos'] / max(1, end['timing']['ticks']) / 1e6, 4), round(v['worstTick'] / 1e6, 3)) for k, v in secs.items()),
                                     key=lambda x: -x[1])[:14]
        w['levels'] = end.get('levels')
        windows.append(w)
    allrows = [r for csv in (out / 'kdbench-results').glob('window-*.csv') for r in read_window(csv)]
    steady = [r for r in allrows if r['flags'] == 0]
    periods = [r['period'] for r in allrows if r['period'] > 0]
    summary = {'run': out.name, 'windows': windows, 'all': {
        'run': out.name, 'ticks': len(allrows), 'tps': round(1e9 * len(periods) / sum(periods), 3) if periods else None,
        'over50': sum(1 for r in allrows if r['work'] > 50e6), 'work': stats(steady, 'work'), 'kingdoms': stats(steady, 'kingdoms'),
        'saveWorkMs': [round(r['work'] / 1e6, 2) for r in allrows if r['flags'] != 0],
        'saveKingdomsMs': [round(r['kingdoms'] / 1e6, 2) for r in allrows if r['flags'] != 0 and r['kingdoms'] >= 0]}}
    (out / 'summary.json').write_text(json.dumps(summary, indent=1))
    return summary


def main():
    p = argparse.ArgumentParser()
    sub = p.add_subparsers(dest='cmd', required=True)
    a = sub.add_parser('prepare')
    a.add_argument('--jar', required=True)
    a.add_argument('--out', required=True)
    a.add_argument('--settlements', type=int, default=15)
    a.add_argument('--residents', type=int, default=30)
    a.add_argument('--background', type=int, default=4)
    a.add_argument('--age', type=int, default=12000)
    a.add_argument('--cpus', default='0-11')
    a.add_argument('--timeout', type=int, default=7200)
    a.add_argument('--mods-dir', help='companion jars to add (the representative stack)')
    b = sub.add_parser('run')
    b.add_argument('--jar', required=True)
    b.add_argument('--fixture')
    b.add_argument('--scenario', required=True)
    b.add_argument('--out', required=True)
    b.add_argument('--perf', action='store_true')
    b.add_argument('--spark', dest='spark_mode', choices=['normal', 'spikes'])
    b.add_argument('--spark-jar', dest='spark', default='/home/otectus/Documents/curseforge/minecraft/Instances/MC Eternal 2/mods/spark-1.10.53-forge.jar')
    b.add_argument('--jfr', action='store_true')
    b.add_argument('--keep-world', action='store_true')
    b.add_argument('--quick', action='store_true', help='600-tick warm-up and windows (smoke tests only)')
    b.add_argument('--window-ticks', type=int)
    b.add_argument('--warmup', type=int)
    b.add_argument('--windows', type=int)
    b.add_argument('--spark-seconds', type=int, default=300)
    b.add_argument('--cpus', default='0-11')
    b.add_argument('--mods-dir')
    b.add_argument('--timeout', type=int, default=4 * 3600)
    i = sub.add_parser('inflate')
    i.add_argument('--jar', required=True)
    i.add_argument('--fixture', required=True)
    i.add_argument('--out', required=True)
    i.add_argument('--ledger', type=int, default=20000)
    i.add_argument('--news', type=int, default=2000)
    i.add_argument('--applied', type=int, default=10000)
    i.add_argument('--former', type=int, default=2000)
    i.add_argument('--edits', type=int, default=20000)
    i.add_argument('--add-settlements', type=int, default=0)
    i.add_argument('--cpus', default='0-11')
    i.add_argument('--mods-dir')
    s = sub.add_parser('summarize')
    s.add_argument('runs', nargs='+')
    args = p.parse_args()
    if args.cmd == 'prepare':
        prepare(args)
    elif args.cmd == 'inflate':
        inflate(args)
    elif args.cmd == 'run':
        run(args)
    else:
        for r in args.runs:
            if (pathlib.Path(r) / 'kdbench-results').exists():
                print(json.dumps(summarize_run(r)['all']))


if __name__ == '__main__':
    main()
