#!/usr/bin/env python3
"""Locates the external prerequisites of the acceptance tooling, so a clean checkout runs on any machine (F16).

Nothing here assumes a path on the maintainer's machine. Each prerequisite is read, in order, from an environment
variable or from tools/test/local-environment.json (git-ignored; copy local-environment.example.json). A missing one
stops the calling script with a message naming the variable to set. Licence acceptance is never assumed: the server
EULA must be a file you have accepted yourself.

  MCAKINGDOMS_ACCEPT_EULA     set to true to state that you accept the Minecraft EULA for the temporary test servers
  MCAKINGDOMS_EULA            alternatively, an eula.txt you accepted yourself (eula=true), copied into each fresh server folder
  MCAKINGDOMS_MC_INSTALL      a Minecraft launcher install root (versions/, libraries/, assets/), for client harnesses
  MCAKINGDOMS_PACK            a modpack instance folder with mods/, for full-pack runs (MCA, Townstead, Recruits, ...)
  MCAKINGDOMS_XVFB            an Xvfb binary for headless client runs (defaults to Xvfb on PATH)
  MCAKINGDOMS_JAVA            a Java 17 binary (defaults to $JAVA_HOME/bin/java, then java on PATH)
  MCAKINGDOMS_GRADLEW_QUIET   an optional quiet Gradle wrapper; without it ./gradlew runs with its log under build/

Run `python3 -I tools/test/environment.py` to see which prerequisites are found.
"""
import json, os, pathlib, shutil, subprocess, sys
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))  # outcome.py, for scripts run from other folders

ROOT = pathlib.Path(__file__).resolve().parents[2]
LOCAL = ROOT / 'tools/test/local-environment.json'

PREREQUISITES = {
    'MCAKINGDOMS_ACCEPT_EULA': 'true when you accept the Minecraft EULA (https://aka.ms/MinecraftEULA) for temporary test servers',
    'MCAKINGDOMS_EULA': 'an eula.txt you accepted (eula=true) for the Minecraft server EULA',
    'MCAKINGDOMS_MC_INSTALL': 'a Minecraft launcher install root with versions/, libraries/ and assets/',
    'MCAKINGDOMS_PACK': 'a modpack instance folder containing mods/ with the provider jars',
    'MCAKINGDOMS_XVFB': 'an Xvfb binary for headless clients',
    'MCAKINGDOMS_JAVA': 'a Java 17 binary',
    'MCAKINGDOMS_GRADLEW_QUIET': 'an optional quiet Gradle wrapper script',
}


def _local():
    if is_truthy(os.environ.get('MCAKINGDOMS_IGNORE_LOCAL_ENV')):
        return {}
    try:
        return json.loads(LOCAL.read_text())
    except (OSError, ValueError):
        return {}


def is_truthy(raw):
    """True only for explicit affirmative boolean strings."""
    return str(raw or '').strip().lower() in ('1', 'true', 'yes')


def value(name):
    """The configured value of one prerequisite, or None."""
    found = os.environ.get(name) or _local().get(name)
    return found or None


def fail(name, detail=''):
    """A missing prerequisite: the calling check is SKIPPED (FAIL in release mode), never passed (H04)."""
    import outcome
    outcome.finish('SKIPPED', f'missing prerequisite {name}: {PREREQUISITES.get(name, name)}. {detail}'
                   f'Set the environment variable or add it to {LOCAL.relative_to(ROOT)} (see local-environment.example.json).')


def path(name, required=True, kind='any'):
    raw = value(name)
    if raw is None:
        if required: fail(name)
        return None
    found = pathlib.Path(raw).expanduser()
    if kind == 'file' and not found.is_file() or kind == 'dir' and not found.is_dir() or kind == 'any' and not found.exists():
        if required: fail(name, f'{found} does not exist. ')
        return None
    return found


def eula_accepted():
    """Returns True only when the Minecraft EULA has been explicitly accepted by the caller."""
    if is_truthy(value('MCAKINGDOMS_ACCEPT_EULA')):
        return True
    raw = value('MCAKINGDOMS_EULA')
    if not raw:
        return False
    found = pathlib.Path(raw).expanduser()
    if not found.is_file():
        return False
    try:
        text = found.read_text(errors='replace')
    except OSError:
        return False
    return any(line.strip().lower() == 'eula=true' for line in text.splitlines())


def require_eula(name=None):
    """Validates explicit EULA acceptance before server setup or downloads; skips clearly when absent (H04)."""
    import outcome
    if is_truthy(value('MCAKINGDOMS_ACCEPT_EULA')):
        return ('env', None)
    raw_eula = value('MCAKINGDOMS_EULA')
    if raw_eula:
        source = pathlib.Path(raw_eula).expanduser()
        if not source.is_file():
            outcome.finish(
                'SKIPPED',
                f'missing prerequisite MCAKINGDOMS_EULA: {source} does not exist. '
                f'Accept https://aka.ms/MinecraftEULA and set MCAKINGDOMS_ACCEPT_EULA=true or point MCAKINGDOMS_EULA '
                f'at an accepted eula.txt (or configure {LOCAL.relative_to(ROOT)}).',
                name,
            )
        try:
            text = source.read_text(errors='replace')
        except OSError as failure:
            outcome.finish(
                'SKIPPED',
                f'could not read MCAKINGDOMS_EULA ({source}): {failure}. '
                f'Set MCAKINGDOMS_ACCEPT_EULA=true or fix {source}.',
                name,
            )
        if not any(line.strip().lower() == 'eula=true' for line in text.splitlines()):
            outcome.finish(
                'SKIPPED',
                f'MCAKINGDOMS_EULA ({source}) does not contain eula=true; accept https://aka.ms/MinecraftEULA yourself first.',
                name,
            )
        return ('file', source)
    raw_accept = value('MCAKINGDOMS_ACCEPT_EULA')
    detail = f' (MCAKINGDOMS_ACCEPT_EULA={raw_accept!r} is not accepted)' if raw_accept is not None else ''
    outcome.finish(
        'SKIPPED',
        f'Minecraft EULA not accepted{detail}: set MCAKINGDOMS_ACCEPT_EULA=true or MCAKINGDOMS_EULA=/path/to/eula.txt '
        f'(only if you accept https://aka.ms/MinecraftEULA), or add it to {LOCAL.relative_to(ROOT)}.',
        name,
    )


def eula(destination, name=None):
    """Writes the server EULA acceptance into a fresh server folder, only from an explicit acceptance: MCAKINGDOMS_ACCEPT_EULA=true,
    or an eula.txt you accepted named by MCAKINGDOMS_EULA. Acceptance is never assumed or inherited silently (H04)."""
    mode, source = require_eula(name=name)
    dest_file = pathlib.Path(destination) / 'eula.txt'
    if mode == 'env':
        dest_file.write_text('# Accepted for this temporary test server by MCAKINGDOMS_ACCEPT_EULA=true\n'
                             '# https://aka.ms/MinecraftEULA\neula=true\n')
        return
    shutil.copy2(source, dest_file)


def install():
    return path('MCAKINGDOMS_MC_INSTALL', kind='dir')


def pack():
    return path('MCAKINGDOMS_PACK', kind='dir')


def pack_mods():
    mods = pack() / 'mods'
    if not mods.is_dir(): fail('MCAKINGDOMS_PACK', f'{mods} is not a folder. ')
    return mods


def xvfb(required=True):
    configured = path('MCAKINGDOMS_XVFB', required=False, kind='file')
    if configured: return configured
    found = shutil.which('Xvfb')
    if found: return pathlib.Path(found)
    if required: fail('MCAKINGDOMS_XVFB')
    return None


def java():
    configured = path('MCAKINGDOMS_JAVA', required=False, kind='file')
    if configured: return str(configured)
    home = os.environ.get('JAVA_HOME')
    if home and (pathlib.Path(home) / 'bin/java').is_file(): return str(pathlib.Path(home) / 'bin/java')
    found = shutil.which('java')
    if found: return found
    fail('MCAKINGDOMS_JAVA')


def gradle(task, *extra):
    """Runs a Gradle task; returns (exit code, log path). Uses the quiet wrapper when one is configured."""
    quiet = path('MCAKINGDOMS_GRADLEW_QUIET', required=False, kind='file')
    if quiet:
        result = subprocess.run([str(quiet), str(ROOT), task, *extra], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        print(result.stdout, end='')
        log = next((line[5:] for line in result.stdout.splitlines() if line.startswith('log: ')), None)
        return result.returncode, pathlib.Path(log) if log else None
    logs = ROOT / 'build/test-logs'
    logs.mkdir(parents=True, exist_ok=True)
    log = logs / f'gradle-{task}.log'
    with log.open('w') as out:
        code = subprocess.run(['./gradlew', task, '--console=plain', *extra], cwd=ROOT, stdout=out, stderr=subprocess.STDOUT).returncode
    print(('PASS' if code == 0 else 'FAIL') + f' - {task}\nlog: {log}')
    return code, log


def report():
    """Prints each prerequisite and whether it was found."""
    for name, meaning in PREREQUISITES.items():
        if name == 'MCAKINGDOMS_XVFB': found = xvfb(required=False)
        elif name == 'MCAKINGDOMS_JAVA':
            try: found = java()
            except SystemExit: found = None
        elif name == 'MCAKINGDOMS_ACCEPT_EULA':
            raw = value(name)
            found = raw if is_truthy(raw) else None
        else: found = path(name, required=False, kind={'MCAKINGDOMS_EULA': 'file', 'MCAKINGDOMS_GRADLEW_QUIET': 'file'}.get(name, 'dir'))
        print(f'{"found  " if found else "missing"} {name:28} {found or meaning}')


if __name__ == '__main__':
    report()
