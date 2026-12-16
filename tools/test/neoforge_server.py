#!/usr/bin/env python3
"""Prepares build/neoforge-server, the dedicated-server libraries the packaged NeoForge suites link to. Downloads the
NeoForge installer named by gradle.properties from NeoForged Maven, checks it against published SHA-256 and SHA-1
digests, and runs --installServer. Does nothing when the libraries are already there.
Run: python3 -I tools/test/neoforge_server.py"""
import argparse, hashlib, http.client, pathlib, re, subprocess, sys, time, urllib.error, urllib.request
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import environment, outcome

ROOT = environment.ROOT
USER_AGENT = 'MCAKingdoms-CI/1.0 (+https://github.com/otectus/MCAKingdoms)'
HEADERS = {'User-Agent': USER_AGENT, 'Accept': '*/*'}
TRANSIENT_HTTP_CODES = {408, 429, 500, 502, 503, 504}
DIGEST_LENGTHS = {'sha256': 64, 'sha1': 40}
INSTALL_TIMEOUT_SECONDS = 600


class DownloadError(RuntimeError):
    """Raised when downloading or validating the NeoForge installer fails."""


def _display_path(path, root):
    try:
        return str(path.relative_to(root))
    except ValueError:
        return str(path)


def load_properties(root=None):
    base = pathlib.Path(root) if root is not None else environment.ROOT
    props = {}
    for line in (base / 'gradle.properties').read_text(encoding='utf-8').splitlines():
        stripped = line.strip()
        if '=' in stripped and not stripped.startswith('#'):
            key, val = stripped.split('=', 1)
            props[key.strip()] = val.strip()
    return props


def installer_urls(neo_version):
    base = f'https://maven.neoforged.net/releases/net/neoforged/neoforge/{neo_version}/neoforge-{neo_version}-installer.jar'
    return {'jar': base, 'sha256': base + '.sha256', 'sha1': base + '.sha1'}


def make_request(url):
    return urllib.request.Request(url, headers=dict(HEADERS))


def format_http_error(url, err, body=b''):
    headers = getattr(err, 'headers', None) or {}
    diag_headers = []
    for name in ('server', 'cf-ray', 'content-type', 'retry-after'):
        val = headers.get(name) or headers.get(name.title())
        if val:
            diag_headers.append(f'{name}={val}')
    snippet = ' '.join(body.decode('utf-8', errors='replace').split())[:200]
    parts = [f'{url}: HTTP {err.code} {err.reason}']
    if diag_headers:
        parts.append('[' + ', '.join(diag_headers) + ']')
    if snippet:
        parts.append(f'body={snippet!r}')
    return ' '.join(parts)


def _retry_delay(attempt, err=None):
    headers = getattr(err, 'headers', None) if err is not None else None
    if headers:
        raw = headers.get('Retry-After') or headers.get('retry-after')
        if raw is not None:
            try:
                return min(30.0, max(1.0, float(str(raw).strip())))
            except ValueError:
                pass
    return min(30.0, 2.0 * (2 ** (attempt - 1)))


def _run_with_retries(url, timeout, retries, allow_404, reader, opener=None, sleep_fn=None):
    open_fn = opener or urllib.request.urlopen
    sleep = sleep_fn or time.sleep
    attempts = max(1, int(retries))
    for attempt in range(1, attempts + 1):
        try:
            with open_fn(make_request(url), timeout=timeout) as resp:
                return reader(resp)
        except urllib.error.HTTPError as err:
            try:
                if allow_404 and err.code == 404:
                    return None
                try:
                    body = err.read(256)
                except Exception:
                    body = b''
                detail = format_http_error(url, err, body)
                if err.code in TRANSIENT_HTTP_CODES and attempt < attempts:
                    delay = _retry_delay(attempt, err)
                    print(f'Retry {attempt}/{attempts - 1} in {delay:.1f}s after transient HTTP error: {detail}', flush=True)
                    sleep(delay)
                    continue
                raise DownloadError(detail) from err
            finally:
                err.close()
        except (urllib.error.URLError, http.client.HTTPException, TimeoutError, ConnectionError, OSError) as err:
            detail = f'{url}: {type(err).__name__}: {err}'
            if attempt < attempts:
                delay = _retry_delay(attempt)
                print(f'Retry {attempt}/{attempts - 1} in {delay:.1f}s after network error: {detail}', flush=True)
                sleep(delay)
                continue
            raise DownloadError(detail) from err


def fetch_checksum(url, algorithm, retries=4, opener=None, sleep_fn=None):
    text = _run_with_retries(
        url,
        timeout=60,
        retries=retries,
        allow_404=(algorithm == 'sha256'),
        reader=lambda resp: resp.read().decode('utf-8', errors='replace'),
        opener=opener,
        sleep_fn=sleep_fn,
    )
    if text is None:
        return None
    tokens = text.strip().split()
    digest = tokens[0].lower() if tokens else ''
    expected_len = DIGEST_LENGTHS[algorithm]
    if not re.fullmatch(rf'[0-9a-f]{{{expected_len}}}', digest):
        raise DownloadError(f'invalid {algorithm} checksum payload from {url}: {text.strip()[:120]!r}')
    return digest


def verify_digests(path, expected_digests):
    hashers = {alg: hashlib.new(alg) for alg in expected_digests}
    with pathlib.Path(path).open('rb') as handle:
        while True:
            chunk = handle.read(65536)
            if not chunk:
                break
            for hasher in hashers.values():
                hasher.update(chunk)
    mismatches = []
    for alg, expected in expected_digests.items():
        actual = hashers[alg].hexdigest()
        if actual != expected:
            mismatches.append(f'{alg} mismatch (expected {expected}, got {actual})')
    return mismatches


def _stream_to_part(resp, part, url):
    expected_len = None
    headers = getattr(resp, 'headers', None)
    if headers is not None:
        raw_len = headers.get('Content-Length') or headers.get('content-length')
        if raw_len is not None and str(raw_len).strip().isdigit():
            expected_len = int(str(raw_len).strip())
    written = 0
    with part.open('wb') as handle:
        while True:
            chunk = resp.read(65536)
            if not chunk:
                break
            handle.write(chunk)
            written += len(chunk)
    if expected_len is not None and written != expected_len:
        raise http.client.IncompleteRead(b'', expected_len - written)
    if written == 0:
        raise DownloadError(f'{url}: server returned an empty response body')
    return written


def download_installer(neo_version, target, *, retries=4, force=False, opener=None, sleep_fn=None):
    urls = installer_urls(neo_version)
    expected = {}
    sha256 = fetch_checksum(urls['sha256'], 'sha256', retries=retries, opener=opener, sleep_fn=sleep_fn)
    if sha256:
        expected['sha256'] = sha256
    expected['sha1'] = fetch_checksum(urls['sha1'], 'sha1', retries=retries, opener=opener, sleep_fn=sleep_fn)

    target = pathlib.Path(target)
    target.mkdir(parents=True, exist_ok=True)
    installer = target / 'installer.jar'
    if not force and installer.is_file() and not verify_digests(installer, expected):
        print(f'Reusing verified NeoForge installer in {installer}', flush=True)
        return installer, expected

    part = target / 'installer.jar.part'
    try:
        size = _run_with_retries(
            urls['jar'],
            timeout=120,
            retries=retries,
            allow_404=False,
            reader=lambda resp: _stream_to_part(resp, part, urls['jar']),
            opener=opener,
            sleep_fn=sleep_fn,
        )
        mismatches = verify_digests(part, expected)
        if mismatches:
            raise DownloadError(f"{urls['jar']}: downloaded installer failed integrity check: {'; '.join(mismatches)}")
        part.replace(installer)
        print(f'Downloaded and verified NeoForge {neo_version} installer ({size} bytes, {", ".join(sorted(expected))})', flush=True)
        return installer, expected
    finally:
        if part.exists():
            part.unlink()


def _java_version_banner(java_bin):
    try:
        res = subprocess.run([java_bin, '-version'], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=15)
        for line in res.stdout.splitlines():
            if line.strip():
                return line.strip()
    except (OSError, subprocess.SubprocessError):
        pass
    return 'unknown version'


def _print_log_tail(log, limit=40):
    if not log.is_file():
        return
    lines = log.read_text(errors='replace').splitlines()
    if not lines:
        return
    print(f'--- tail of {log} ({min(len(lines), limit)}/{len(lines)} lines) ---', flush=True)
    for line in lines[-limit:]:
        print(line, flush=True)


def run_installer(java_bin, installer, target, unix_args, log):
    print(f'Installing NeoForge dedicated server using {java_bin} ({_java_version_banner(java_bin)})', flush=True)
    try:
        with log.open('w', encoding='utf-8') as out:
            proc = subprocess.run(
                [java_bin, '-jar', str(installer), '--installServer'],
                cwd=target,
                stdout=out,
                stderr=subprocess.STDOUT,
                timeout=INSTALL_TIMEOUT_SECONDS,
            )
    except subprocess.TimeoutExpired:
        _print_log_tail(log)
        outcome.finish('FAIL', f'the NeoForge installer timed out after {INSTALL_TIMEOUT_SECONDS}s; see {log}', 'neoforge-server')
    except OSError as err:
        outcome.finish('FAIL', f'could not launch the NeoForge installer ({err}); see {log}', 'neoforge-server')
    if proc.returncode != 0:
        _print_log_tail(log)
        outcome.finish('FAIL', f'the NeoForge installer exited {proc.returncode}; see {log}', 'neoforge-server')
    if not unix_args.is_file():
        _print_log_tail(log)
        outcome.finish('FAIL', f'the NeoForge installer exited 0 without creating {unix_args}; see {log}', 'neoforge-server')


def parse_args(argv=None):
    parser = argparse.ArgumentParser(description='Download, verify, and install the NeoForge dedicated server.')
    parser.add_argument('--target', type=pathlib.Path, default=None, help='Target server directory (default: build/neoforge-server)')
    parser.add_argument('--require-eula', action='store_true', help='Require explicit EULA acceptance before checking cache or downloading')
    parser.add_argument('--retries', type=int, default=4, help='Maximum download attempts per file on transient errors')
    parser.add_argument('--force', action='store_true', help='Re-download and re-install even if unix_args.txt already exists')
    return parser.parse_args(argv)


def main(argv=None):
    args = parse_args(argv)
    if args.require_eula:
        environment.require_eula('neoforge-server')
    root = environment.ROOT
    props = load_properties(root)
    neo_version = props['neo_version']
    target = (args.target if args.target else root / 'build/neoforge-server').resolve()
    unix_args = target / f'libraries/net/neoforged/neoforge/{neo_version}/unix_args.txt'
    shown = _display_path(target, root)
    if not args.force and unix_args.is_file():
        outcome.finish('PASS', f'NeoForge {neo_version} server libraries already present in {shown}', 'neoforge-server')
    try:
        installer, _ = download_installer(neo_version, target, retries=args.retries, force=args.force)
    except DownloadError as err:
        outcome.finish('FAIL', f'could not download/verify the NeoForge {neo_version} installer ({err})', 'neoforge-server')
    if args.force and unix_args.exists():
        unix_args.unlink()
    java_bin = environment.java()
    log = target / 'install-console.log'
    run_installer(java_bin, installer, target, unix_args, log)
    outcome.finish('PASS', f'NeoForge {neo_version} server installed in {shown}', 'neoforge-server')


if __name__ == '__main__':
    main()
