#!/usr/bin/env python3
"""Before/after tables from benchmark runs (tools/perf/bench.py run folders).

  python3 tools/perf/report.py build/v041-perf/final > build/v041-perf/final/REPORT.md

Run folders are named <kind>-<scenario>-<build>[-<repeat>] (kind inst = Kingdoms timing on, off = timing off,
spark = spark profiling). Steady ticks exclude the ticks of a save (vanilla autosave or the matched save-all of each
window), which are reported in their own columns. Kingdoms time is the outermost per-tick total of its own handlers
(perf/KingdomsTiming); total time is the whole tick from the first START handler to the last END handler.
"""
import json, pathlib, re, statistics, sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import bench  # noqa: E402

QUIET = 50_000


def load(run):
    out = {'run': run.name}
    summary = bench.summarize_run(run)
    out['all'] = summary['all']
    out['windows'] = summary['windows']
    meta = json.loads((run / 'run.json').read_text()) if (run / 'run.json').exists() else {}
    out['meta'] = meta
    return out


def fmt(x, digits=2):
    return '–' if x is None else f'{x:.{digits}f}'


def window_values(r, key, stat):
    return [w[key][stat] for w in r['windows'] if w.get(key)]


def spread(values):
    if not values:
        return '–'
    return f'{min(values):.2f}–{max(values):.2f}'


def counters(r, name):
    return sum((w.get('timing_counters') or {}).get(name, 0) for w in r['windows'])


def work_done(r, key):
    return sum((w.get('work_done') or {}).get(key, 0) for w in r['windows'])


def main(root):
    root = pathlib.Path(root)
    runs = {}
    for d in sorted(p for p in root.iterdir() if p.is_dir() and (p / 'kdbench-results/done.txt').exists()):
        if not (p := d / 'kdbench-results/done.txt').read_text().startswith('PASS'):
            continue
        runs[d.name] = load(d)
    print('# Benchmark report\n')
    print(f'Source: `{root}`; {len(runs)} completed runs. Times in ms per tick unless stated. "K" = Kingdoms coordination '
          'time (outermost per-tick total of its own handlers); "total" = whole server tick. Steady = ticks without a save.\n')
    # Instrumented pairs
    print('## Kingdoms timing on (A1 = 0.4.0 + timing, B = 0.4.1)\n')
    print('| Scenario | Build | TPS | Total mean | Total p99 | Total max | Ticks >50 ms | K mean | K p50 | K p95 | K p99 | K max | K per window (mean) | K on save ticks (ms) |')
    print('|---|---|---|---|---|---|---|---|---|---|---|---|---|---|')
    scen = sorted({re.sub(r'-(A1|B)$', '', n[len('inst-'):]) for n in runs if n.startswith('inst-')})
    for s in scen:
        for b in ('A1', 'B'):
            r = runs.get(f'inst-{s}-{b}')
            if not r:
                continue
            a = r['all']
            k = a.get('kingdoms') or {}
            print(f"| {s} | {b} | {fmt(a['tps'], 2)} | {fmt(a['work']['mean'])} | {fmt(a['work']['p99'])} | {fmt(a['work']['max'], 1)} | {a['over50']} | "
                  f"{fmt(k.get('mean'), 3)} | {fmt(k.get('p50'), 3)} | {fmt(k.get('p95'), 3)} | {fmt(k.get('p99'), 2)} | {fmt(k.get('max'), 1)} | "
                  f"{spread(window_values(r, 'kingdoms', 'mean'))} | {', '.join(fmt(x, 1) for x in a['saveKingdomsMs'])} |")
    print('\n### Swapping and quiet windows\n')
    print('The reference machine also ran the user\'s other applications, which keep several GB in compressed swap. Windows '
          f'during which more than {QUIET} pages were swapped in machine-wide are noisy; the last columns use only the others.\n')
    print('| Scenario | Build | Swap-ins per window (pages) | Quiet windows | Total mean, quiet windows | K mean, quiet windows |')
    print('|---|---|---|---|---|---|')
    for s in scen:
        for b in ('A1', 'B'):
            r = runs.get(f'inst-{s}-{b}')
            if not r:
                continue
            quiet = [w for w in r['windows'] if w.get('swapIns', 0) < QUIET]
            tm = statistics.fmean(w['work']['mean'] for w in quiet) if quiet else None
            km = statistics.fmean(w['kingdoms']['mean'] for w in quiet if w.get('kingdoms')) if quiet else None
            print(f"| {s} | {b} | {', '.join(str(w.get('swapIns', '–')) for w in r['windows'])} | {len(quiet)} of {len(r['windows'])} | {fmt(tm)} | {fmt(km, 3)} |")
    print('\n### Work completed and queues (sum over the measured windows)\n')
    print('| Scenario | Build | Discovery scans | POI columns read / unloaded skipped | Journal edits examined / applied | Durable passes | Effect batches | Effect wait mean / max (ms) | Production cycles | Caravans delivered | Assessments | Discovery queue at end | Postponed |')
    print('|---|---|---|---|---|---|---|---|---|---|---|---|---|')
    for s in scen:
        for b in ('A1', 'B'):
            r = runs.get(f'inst-{s}-{b}')
            if not r:
                continue
            batches = counters(r, 'effect_batches')
            wait = counters(r, 'effect_wait_nanos') / max(1, batches) / 1e6
            wmax = max(((w.get('timing_counters') or {}).get('effect_wait_max_nanos', 0) for w in r['windows']), default=0) / 1e6
            last = r['windows'][-1] if r['windows'] else {}
            print(f"| {s} | {b} | {counters(r, 'discovery_scans')} | {counters(r, 'poi_columns')} / {counters(r, 'poi_columns_unloaded')} | "
                  f"{counters(r, 'journal_edits_examined')} / {counters(r, 'journal_edits_applied')} | {counters(r, 'realm_passes_durable')} | {batches} | "
                  f"{fmt(wait, 1) if batches else '–'} / {fmt(wmax, 1) if batches else '–'} | {work_done(r, 'cyclesDone')} | {work_done(r, 'caravansDelivered')} | "
                  f"{work_done(r, 'assessments')} | {last.get('discoveryQueued', '–')} | {last.get('discoveryPostponed', '–')} |")
    # Profiler off
    off = {n: r for n, r in runs.items() if n.startswith('off-')}
    if off:
        print('\n## Kingdoms timing off (A0 = unmodified 0.4.0, B = 0.4.1): total server time, run to run\n')
        print('| Scenario | Build | Run | TPS | Mean | p50 | p95 | p99 | Max | Ticks >50 ms | Window means | Save ticks (ms) | GC ms | Swap-ins (pages) | Disk stall (ms) |')
        print('|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|')
        for n in sorted(off):
            m = re.match(r'off-(.+)-(A0|B)-(\d+)$', n)
            if not m:
                continue
            r = off[n]
            a = r['all']
            gc = sum(w['gcMillis'] for w in r['windows'])
            print(f"| {m.group(1)} | {m.group(2)} | {m.group(3)} | {fmt(a['tps'], 2)} | {fmt(a['work']['mean'])} | {fmt(a['work']['p50'])} | {fmt(a['work']['p95'])} | "
                  f"{fmt(a['work']['p99'])} | {fmt(a['work']['max'], 1)} | {a['over50']} | {spread(window_values(r, 'work', 'mean'))} | "
                  f"{', '.join(fmt(x, 0) for x in a['saveWorkMs'])} | {gc} | {sum(w.get('swapIns', 0) for w in r['windows'])} | {sum(w.get('ioFullStallMs', 0) for w in r['windows'])} |")
    sp = {n: r for n, r in runs.items() if n.startswith('spark-')}
    if sp:
        print('\n## spark runs (profiles saved locally, never uploaded)\n')
        print('| Run | TPS | Total mean | p99 | Max | Ticks >50 ms | Profiles |')
        print('|---|---|---|---|---|---|---|')
        for n in sorted(sp):
            a = sp[n]['all']
            files = ', '.join(p.name for p in (root / n).glob('*.sparkprofile')) or 'none saved'
            print(f"| {n} | {fmt(a['tps'], 2)} | {fmt(a['work']['mean'])} | {fmt(a['work']['p99'])} | {fmt(a['work']['max'], 1)} | {a['over50']} | {files} |")
    soak = {n: r for n, r in runs.items() if n.startswith('soak-')}
    for n, r in soak.items():
        print(f'\n## Soak `{n}` (per window)\n')
        print('| Window | TPS | Total mean | Total p99 | K mean | K p99 | K max | Old gen after GC (MB) | GC ms | People | Ledger | World edits | Discovery queued | Loaded chunks (overworld) | Forced chunks |')
        print('|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|')
        for w in r['windows']:
            realm = w.get('realm_end') or {}
            lv = (w.get('levels') or {}).get('minecraft:overworld', {})
            print(f"| {w['window']} | {fmt(w['tps'], 2)} | {fmt(w['work']['mean'])} | {fmt(w['work']['p99'])} | {fmt(w['kingdoms']['mean'], 3)} | {fmt(w['kingdoms']['p99'], 2)} | "
                  f"{fmt(w['kingdoms']['max'], 1)} | {w['oldGenAfterGcMB']} | {w['gcMillis']} | {realm.get('people', '–')} | {realm.get('ledger', '–')} | {realm.get('worldEdits', '–')} | "
                  f"{w.get('discoveryQueued', '–')} | {lv.get('loadedChunks', '–')} | {lv.get('forcedChunks', '–')} |")


if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else 'build/v041-perf/final')
