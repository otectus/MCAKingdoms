#!/usr/bin/env python3
"""Tests for forge_server.py and environment.py EULA/download/integrity handling.
Run: python3 -I tools/test/test_forge_server.py"""
import contextlib, email.message, hashlib, io, json, os, pathlib, sys, tempfile, unittest, urllib.error, urllib.request
from unittest import mock

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import environment, forge_server  # noqa: E402


class FakeResponse:
    def __init__(self, payload, headers=None):
        self._buf = io.BytesIO(payload)
        msg = email.message.Message()
        for k, v in (headers or {}).items():
            msg[k] = str(v)
        self.headers = msg

    def read(self, size=-1):
        return self._buf.read(size)

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


def make_http_error(url, code, reason, body=b'', headers=None):
    msg = email.message.Message()
    for k, v in (headers or {}).items():
        msg[k] = str(v)
    return urllib.error.HTTPError(url, code, reason, msg, io.BytesIO(body))


class ForgeServerTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = pathlib.Path(self.tmp.name) / 'repo'
        self.root.mkdir()
        (self.root / 'gradle.properties').write_text(
            'minecraft_version=1.20.1\nforge_version=47.4.23\n',
            encoding='utf-8',
        )
        self.saved_env = dict(os.environ)
        self.saved_root = environment.ROOT
        self.saved_local = environment.LOCAL
        environment.ROOT = self.root
        environment.LOCAL = self.root / 'tools/test/local-environment.json'
        forge_server.ROOT = self.root
        for key in ('MCAKINGDOMS_ACCEPT_EULA', 'MCAKINGDOMS_EULA', 'MCAKINGDOMS_RELEASE', 'MCAKINGDOMS_IGNORE_LOCAL_ENV'):
            os.environ.pop(key, None)

    def tearDown(self):
        environment.ROOT = self.saved_root
        environment.LOCAL = self.saved_local
        forge_server.ROOT = self.saved_root
        os.environ.clear()
        os.environ.update(self.saved_env)
        self.tmp.cleanup()

    def _run_main(self, *args):
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            try:
                forge_server.main(list(args))
                return 0, buf.getvalue()
            except SystemExit as exc:
                return exc.code, buf.getvalue()

    def test_user_agent_header_sent_and_checksums_verified(self):
        payload = b'fake-forge-installer-jar-content'
        sha256 = hashlib.sha256(payload).hexdigest().encode('ascii')
        sha1 = hashlib.sha1(payload).hexdigest().encode('ascii')
        seen = []

        def fake_urlopen(req, timeout=0):
            seen.append((req.full_url, req.get_header('User-agent')))
            if req.full_url.endswith('.sha256'):
                return FakeResponse(sha256)
            if req.full_url.endswith('.sha1'):
                return FakeResponse(sha1)
            return FakeResponse(payload, headers={'Content-Length': str(len(payload))})

        target = self.root / 'build/forge-server'
        with mock.patch('urllib.request.urlopen', side_effect=fake_urlopen):
            installer, digests = forge_server.download_installer('1.20.1-47.4.23', target, sleep_fn=lambda _: None)

        self.assertEqual(len(seen), 3)
        for _, ua in seen:
            self.assertEqual(ua, forge_server.USER_AGENT)
        self.assertEqual(installer.read_bytes(), payload)
        self.assertEqual(digests['sha256'], sha256.decode())
        self.assertEqual(digests['sha1'], sha1.decode())
        self.assertFalse((target / 'installer.jar.part').exists())

    def test_http_403_fails_fast_without_retry_and_reports_diagnostics(self):
        calls = []

        def fake_urlopen(req, timeout=0):
            calls.append(req.full_url)
            raise make_http_error(
                req.full_url,
                403,
                'Forbidden',
                body=b'error code: 1010\n',
                headers={'Server': 'cloudflare', 'CF-RAY': 'abc123-ATL'},
            )

        target = self.root / 'build/forge-server'
        with mock.patch('urllib.request.urlopen', side_effect=fake_urlopen):
            code, out = self._run_main('--target', str(target), '--retries', '4')

        self.assertEqual(code, 1)
        self.assertEqual(len(calls), 1)
        self.assertIn('FAIL: forge-server:', out)
        self.assertIn('HTTP 403 Forbidden', out)
        self.assertIn('cf-ray=abc123-ATL', out)
        self.assertIn('error code: 1010', out)

    def test_transient_503_and_urlerror_retry_then_succeed(self):
        payload = b'retried-forge-installer'
        sha256 = hashlib.sha256(payload).hexdigest().encode('ascii')
        sha1 = hashlib.sha1(payload).hexdigest().encode('ascii')
        jar_attempts = {'n': 0}
        sleeps = []

        def fake_urlopen(req, timeout=0):
            if req.full_url.endswith('.sha256'):
                return FakeResponse(sha256)
            if req.full_url.endswith('.sha1'):
                return FakeResponse(sha1)
            jar_attempts['n'] += 1
            if jar_attempts['n'] == 1:
                raise make_http_error(req.full_url, 503, 'Service Unavailable', headers={'Retry-After': '2'})
            if jar_attempts['n'] == 2:
                raise urllib.error.URLError('temporary DNS failure')
            return FakeResponse(payload, headers={'Content-Length': str(len(payload))})

        target = self.root / 'build/forge-server'
        installer, _ = forge_server.download_installer(
            '1.20.1-47.4.23',
            target,
            retries=4,
            opener=fake_urlopen,
            sleep_fn=sleeps.append,
        )
        self.assertEqual(jar_attempts['n'], 3)
        self.assertEqual(len(sleeps), 2)
        self.assertEqual(installer.read_bytes(), payload)

    def test_checksum_mismatch_fails_cleans_part_and_skips_java(self):
        payload = b'corrupted-installer'
        wrong_sha256 = ('0' * 64).encode('ascii')
        sha1 = hashlib.sha1(payload).hexdigest().encode('ascii')

        def fake_urlopen(req, timeout=0):
            if req.full_url.endswith('.sha256'):
                return FakeResponse(wrong_sha256)
            if req.full_url.endswith('.sha1'):
                return FakeResponse(sha1)
            return FakeResponse(payload)

        target = self.root / 'build/forge-server'
        with mock.patch('urllib.request.urlopen', side_effect=fake_urlopen), mock.patch('subprocess.run') as sub_run:
            code, out = self._run_main('--target', str(target))

        self.assertEqual(code, 1)
        self.assertIn('FAIL: forge-server:', out)
        self.assertIn('sha256 mismatch', out)
        self.assertFalse((target / 'installer.jar.part').exists())
        self.assertFalse((target / 'installer.jar').exists())
        sub_run.assert_not_called()

    def test_sha1_mismatch_fails_when_sha256_is_404(self):
        payload = b'corrupted-sha1'
        wrong_sha1 = ('f' * 40).encode('ascii')

        def fake_urlopen(req, timeout=0):
            if req.full_url.endswith('.sha256'):
                raise make_http_error(req.full_url, 404, 'Not Found')
            if req.full_url.endswith('.sha1'):
                return FakeResponse(wrong_sha1)
            return FakeResponse(payload)

        target = self.root / 'build/forge-server'
        with mock.patch('urllib.request.urlopen', side_effect=fake_urlopen):
            code, out = self._run_main('--target', str(target))

        self.assertEqual(code, 1)
        self.assertIn('sha1 mismatch', out)
        self.assertFalse((target / 'installer.jar.part').exists())

    def test_require_eula_skips_cleanly_before_network_or_mkdir_and_fails_in_release_mode(self):
        target = self.root / 'build/eula-skip-target'
        with mock.patch('urllib.request.urlopen') as mocked_url:
            code, out = self._run_main('--require-eula', '--target', str(target))
            self.assertEqual(code, 3)
            self.assertIn('SKIPPED: forge-server:', out)
            self.assertIn('MCAKINGDOMS_ACCEPT_EULA=true', out)
            self.assertFalse(target.exists())
            mocked_url.assert_not_called()

            os.environ['MCAKINGDOMS_RELEASE'] = '1'
            code_rel, out_rel = self._run_main('--require-eula', '--target', str(target))
            self.assertEqual(code_rel, 1)
            self.assertIn('FAIL: forge-server: skipped in release mode:', out_rel)
            mocked_url.assert_not_called()

    def test_environment_eula_helpers_and_ignore_local_env(self):
        eula_valid = self.root / 'valid_eula.txt'
        eula_valid.write_text('# accepted\neula=true\n', encoding='utf-8')
        eula_false = self.root / 'false_eula.txt'
        eula_false.write_text('eula=false\n', encoding='utf-8')

        self.assertFalse(environment.eula_accepted())
        os.environ['MCAKINGDOMS_ACCEPT_EULA'] = 'false'
        self.assertFalse(environment.eula_accepted())
        os.environ['MCAKINGDOMS_ACCEPT_EULA'] = 'true'
        self.assertTrue(environment.eula_accepted())
        self.assertEqual(environment.require_eula('test'), ('env', None))

        os.environ.pop('MCAKINGDOMS_ACCEPT_EULA')
        os.environ['MCAKINGDOMS_EULA'] = str(eula_false)
        self.assertFalse(environment.eula_accepted())
        with self.assertRaises(SystemExit) as bad_eula:
            with contextlib.redirect_stdout(io.StringIO()):
                environment.require_eula('test')
        self.assertEqual(bad_eula.exception.code, 3)

        os.environ['MCAKINGDOMS_EULA'] = str(eula_valid)
        self.assertTrue(environment.eula_accepted())
        self.assertEqual(environment.require_eula('test'), ('file', eula_valid))

        os.environ.pop('MCAKINGDOMS_EULA')
        (self.root / 'tools/test').mkdir(parents=True)
        (self.root / 'tools/test/local-environment.json').write_text(
            json.dumps({'MCAKINGDOMS_EULA': str(eula_valid)}),
            encoding='utf-8',
        )
        self.assertTrue(environment.eula_accepted())
        os.environ['MCAKINGDOMS_IGNORE_LOCAL_ENV'] = '1'
        self.assertFalse(environment.eula_accepted())

    def test_installer_failure_and_missing_unix_args_fail_with_log_tail(self):
        payload = b'valid-installer'
        sha256 = hashlib.sha256(payload).hexdigest().encode('ascii')
        sha1 = hashlib.sha1(payload).hexdigest().encode('ascii')

        def fake_urlopen(req, timeout=0):
            if req.full_url.endswith('.sha256'):
                return FakeResponse(sha256)
            if req.full_url.endswith('.sha1'):
                return FakeResponse(sha1)
            return FakeResponse(payload)

        def fake_run(cmd, **kwargs):
            if '-version' in cmd:
                return mock.Mock(returncode=0, stdout='openjdk version "17.0.21"\n')
            stdout = kwargs['stdout']
            stdout.write('Line 1\nException in thread "main" java.lang.RuntimeException: boom\n')
            return mock.Mock(returncode=1)

        target = self.root / 'build/forge-server'
        with mock.patch('urllib.request.urlopen', side_effect=fake_urlopen), \
             mock.patch('environment.java', return_value='/usr/bin/java'), \
             mock.patch('subprocess.run', side_effect=fake_run):
            code, out = self._run_main('--target', str(target))

        self.assertEqual(code, 1)
        self.assertIn('FAIL: forge-server: the Forge installer exited 1', out)
        self.assertIn('java.lang.RuntimeException: boom', out)

        def fake_run_missing_unix_args(cmd, **kwargs):
            if '-version' in cmd:
                return mock.Mock(returncode=0, stdout='openjdk version "17.0.21"\n')
            kwargs['stdout'].write('Installed nothing useful\n')
            return mock.Mock(returncode=0)

        with mock.patch('urllib.request.urlopen', side_effect=fake_urlopen), \
             mock.patch('environment.java', return_value='/usr/bin/java'), \
             mock.patch('subprocess.run', side_effect=fake_run_missing_unix_args):
            code2, out2 = self._run_main('--target', str(target))

        self.assertEqual(code2, 1)
        self.assertIn('without creating', out2)
        self.assertIn('Installed nothing useful', out2)


if __name__ == '__main__':
    unittest.main(verbosity=1)
