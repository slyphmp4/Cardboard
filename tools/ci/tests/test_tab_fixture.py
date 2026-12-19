"""TAB fixture download and integrity regression tests (no external network)."""
import hashlib
import io
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import release_stack as stack


class TabFixtureTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.target = Path(directory.name) / 'tab.zip'
        self.payload = b'pinned bukkit jar'
        self.jar_name = 'TAB v6.2.2-SNAPSHOT+2219.jar'
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, 'w') as archive:
            archive.writestr(self.jar_name, self.payload)
            archive.writestr('other.jar', b'not the pinned jar')
        self.archive = buffer.getvalue()
        self.lock = {
            'url': 'https://api.github.com/repos/NEZNAMY/TAB/actions/artifacts/123/zip',
            'fallback_url': 'https://nightly.link/NEZNAMY/TAB/actions/artifacts/123.zip',
            'artifact_id': 123,
            'sha256': hashlib.sha256(self.archive).hexdigest(),
            'jar': self.jar_name,
            'jar_sha256': hashlib.sha256(self.payload).hexdigest(),
        }
        self.enterContext(patch.dict(stack.LOCK, {'TAB': self.lock}))
        self.enterContext(patch.dict(os.environ, {'TAB_ARTIFACT_TOKEN': 'test-token'}))
        self.curl = self.enterContext(patch.object(stack.subprocess, 'run'))
        self.mirror = self.enterContext(patch.object(stack.harness, 'download'))

    def write_curl(self, args, **kwargs):
        Path(args[args.index('--output') + 1]).write_bytes(self.archive)
        self.assertIn('test-token', kwargs['input'])
        self.assertNotIn('test-token', ' '.join(args))
        self.assertNotIn('--location-trusted', args)

    def test_stable_release_uses_no_token_and_checks_supplied_bytes(self):
        item = {'url': 'https://github.com/NEZNAMY/TAB/releases/download/test/TAB.jar',
                'sha256': hashlib.sha256(self.payload).hexdigest()}
        target = self.target.parent / 'pinned' / 'tab.jar'
        plugins = self.target.parent / 'plugins'
        with patch.dict(stack.LOCK, {'TAB': item}), patch.dict(os.environ, {'TAB_ARTIFACT_PATH': str(target)}):
            stack.fetch_tab_fixture(target)
            self.mirror.assert_called_once_with(item['url'], target, 'sha256', item['sha256'])
            self.curl.assert_not_called()
            target.write_bytes(b'wrong')
            with self.assertRaisesRegex(AssertionError, 'release SHA-256'):
                stack.install(plugins, 'TAB')
            self.assertFalse((plugins / 'TAB.jar').exists())
            target.write_bytes(self.payload)
            stack.install(plugins, 'TAB')
            self.assertEqual(self.payload, (plugins / 'TAB.jar').read_bytes())

    def test_official_download_and_pinned_jar(self):
        self.curl.side_effect = self.write_curl
        stack.fetch_tab_archive(self.target)
        self.assertEqual(stack.verify_tab_archive(self.target), self.payload)
        self.mirror.assert_not_called()
        self.assertFalse(self.target.with_suffix('.zip.part').exists())

    def test_mirror_only_on_transport_failure(self):
        self.curl.side_effect = subprocess.CalledProcessError(22, ['curl'])
        def mirror(url, path, algorithm, digest):
            self.assertEqual(url, self.lock['fallback_url'])
            self.assertEqual(digest, self.lock['sha256'])
            Path(path).write_bytes(self.archive)
        self.mirror.side_effect = mirror
        stack.fetch_tab_archive(self.target)
        self.assertEqual(stack.verify_tab_archive(self.target), self.payload)
        self.mirror.assert_called_once()

    def test_corrupted_archive_fails_without_fallback(self):
        def corrupt(args, **kwargs):
            Path(args[args.index('--output') + 1]).write_bytes(b'wrong')
        self.curl.side_effect = corrupt
        with self.assertRaisesRegex(AssertionError, 'archive SHA-256'):
            stack.fetch_tab_archive(self.target)
        self.mirror.assert_not_called()
        self.assertFalse(self.target.exists())
        self.assertFalse(self.target.with_suffix('.zip.part').exists())

    def test_wrong_jar_digest_fails_closed(self):
        self.target.write_bytes(self.archive)
        self.lock['jar_sha256'] = '0' * 64
        with self.assertRaisesRegex(AssertionError, 'JAR SHA-256'):
            stack.fetch_tab_archive(self.target)
        self.curl.assert_not_called()
        self.mirror.assert_not_called()

    def test_unexpected_api_url_never_receives_token(self):
        self.lock['url'] = 'https://example.invalid/artifact'
        with self.assertRaisesRegex(AssertionError, 'unexpected artifact URL'):
            stack.fetch_tab_archive(self.target)
        self.curl.assert_not_called()
        self.mirror.assert_not_called()


if __name__ == '__main__':
    unittest.main()
