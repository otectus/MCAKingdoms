#!/usr/bin/env python3
"""Fresh packaged-server integration checks for NeoForge 1.21.1."""
import argparse, gzip, hashlib, pathlib, shutil, subprocess, sys, time
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import environment, outcome


def _print_log_tail(log, limit=60):
    if not log.is_file():
        return
    lines = log.read_text(errors='replace').splitlines()
    if not lines:
        return
    print(f'--- tail of {log} ({min(len(lines), limit)}/{len(lines)} lines) ---', flush=True)
    for line in lines[-limit:]:
        print(line, flush=True)


def _load_properties(root):
    props = {}
    for line in (root / 'gradle.properties').read_text(encoding='utf-8').splitlines():
        stripped = line.strip()
        if '=' in stripped and not stripped.startswith('#'):
            key, val = stripped.split('=', 1)
            props[key.strip()] = val.strip()
    return props


def main():
    p = argparse.ArgumentParser(description='Run packaged NeoForge dedicated-server smoke checks.')
    p.add_argument('--work-dir', required=True, type=pathlib.Path)
    p.add_argument('--server-dir', type=pathlib.Path, default=None)
    p.add_argument('--phase', default='politics', choices=('politics',))
    p.add_argument('--standalone', action='store_true')
    args = p.parse_args()

    environment.require_eula('dedicated-server-smoke')
    root = pathlib.Path(__file__).resolve().parents[2]
    work = args.work_dir.resolve()
    server_dir = (args.server_dir if args.server_dir else root / 'build/neoforge-server').resolve()
    props = _load_properties(root)
    neo_version = props['neo_version']
    unix_args_rel = f'libraries/net/neoforged/neoforge/{neo_version}/unix_args.txt'
    if not (server_dir / 'libraries').is_dir() or not (server_dir / unix_args_rel).is_file():
        outcome.finish(
            'FAIL',
            f'missing NeoForge dedicated server libraries in {server_dir} (expected {unix_args_rel}); '
            'run python3 -I tools/test/neoforge_server.py first',
            'dedicated-server-smoke',
        )
    if work.exists():
        raise SystemExit(f'Refusing to reuse {work}')

    work.mkdir(parents=True)
    (work / 'mods').mkdir()
    (work / 'libraries').symlink_to(server_dir / 'libraries', target_is_directory=True)
    mod_jar = f"{props['mod_id']}-{props['mod_version']}-standalone.jar" if args.standalone else f"{props['mod_id']}-{props['mod_version']}.jar"
    jars = [
        root / 'build/libs' / mod_jar,
        root / 'build/test-artifacts' / f"{props['mod_id']}-{props['mod_version']}-acceptance.jar",
    ]
    for jar in jars:
        if not jar.is_file():
            outcome.finish('FAIL', f'missing packaged jar {jar}; run productionTestJar first', 'dedicated-server-smoke')
        shutil.copy2(jar, work / 'mods' / jar.name)
    (work / 'artifacts.sha256').write_text(
        ''.join(hashlib.sha256(j.read_bytes()).hexdigest() + '  ' + j.name + '\n' for j in jars),
        encoding='utf-8',
    )
    environment.eula(work, name='dedicated-server-smoke')
    (work / 'server.properties').write_text(
        'online-mode=false\nserver-ip=127.0.0.1\nserver-port=0\nlevel-type=minecraft:flat\n'
        'generate-structures=false\nview-distance=2\nsimulation-distance=2\nspawn-protection=0\n'
        'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},'
        '{"block":"minecraft:grass_block","height":1}],"biome":"minecraft:plains"}\n',
        encoding='utf-8',
    )

    def boot(phase):
        log = work / f'{phase}.log'
        with log.open('w', encoding='utf-8') as out:
            proc = subprocess.Popen(
                [environment.java(), '-Xmx2G', f'-Dmcakingdoms.acceptance.integration={phase}', f'@{unix_args_rel}', 'nogui'],
                cwd=work,
                stdin=subprocess.PIPE,
                stdout=out,
                stderr=out,
                text=True,
            )
            try:
                deadline = time.monotonic() + 180
                while proc.poll() is None and time.monotonic() < deadline:
                    time.sleep(0.25)
                if proc.poll() is None:
                    _print_log_tail(log)
                    raise RuntimeError(f'Timeout: {log}')
                result = work / 'mca-lifecycle-results.txt'
                if proc.returncode != 0 or not result.exists() or not result.read_text(encoding='utf-8').startswith('PASS integration'):
                    _print_log_tail(log)
                    raise RuntimeError(f'Integration failed (exit={proc.returncode}): {log}')
                print(result.read_text(encoding='utf-8').strip() + f'; log: {log}', flush=True)
                result.unlink()
            finally:
                if proc.poll() is None:
                    proc.terminate()
                    try:
                        proc.wait(timeout=20)
                    except subprocess.TimeoutExpired:
                        proc.kill()
                        proc.wait(timeout=20)

    boot('politics')
    boot('politics-restart')
    save = work / 'world/data/mcakingdoms_politics.dat'
    raw = gzip.decompress(save.read_bytes())
    marker = b'\x03\x00\x06Schema\x00\x00\x00\x01'
    assert marker in raw, f'Schema marker not found in {save}'
    save.write_bytes(gzip.compress(raw.replace(marker, b'\x03\x00\x06Schema\x00\x00\x00\x63', 1)))
    before = hashlib.sha256(save.read_bytes()).hexdigest()
    boot('politics-future')
    assert hashlib.sha256(save.read_bytes()).hexdigest() == before, 'Future-schema political save changed'
    print('PASS political future-schema file remains byte-identical across save/shutdown', flush=True)
    print(f'Artifacts: {work}', flush=True)


if __name__ == '__main__':
    main()
