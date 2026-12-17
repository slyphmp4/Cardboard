"""Regression coverage for transient failures in the CI artifact downloader."""
import hashlib
import http.client
import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import urllib.error

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import port263_hardening as harness


class DownloadTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.target = Path(directory.name) / 'fixture.jar'
        self.payload = b'fixture data'
        self.digest = hashlib.sha256(self.payload).hexdigest()
        self.url = 'https://example.invalid/fixture.jar'
        self.urlopen = self.enterContext(patch.object(harness.urllib.request, 'urlopen'))
        self.sleep = self.enterContext(patch.object(harness.time, 'sleep'))

    def http_error(self, code):
        return urllib.error.HTTPError(self.url, code, 'test error', {}, io.BytesIO())

    def download(self):
        harness.download(self.url, self.target, 'sha256', self.digest)

    def test_http_500_then_success(self):
        self.urlopen.side_effect = [self.http_error(500), io.BytesIO(self.payload)]
        self.download()
        self.assertEqual(self.target.read_bytes(), self.payload)
        self.assertEqual(self.urlopen.call_count, 2)
        self.sleep.assert_called_once_with(2)
        self.assertFalse(self.target.with_suffix('.jar.part').exists())

    def test_transport_failures_then_success(self):
        self.urlopen.side_effect = [
            urllib.error.URLError('temporary DNS failure'),
            TimeoutError(),
            http.client.IncompleteRead(b'incomplete'),
            io.BytesIO(self.payload),
        ]
        self.download()
        self.assertEqual(self.target.read_bytes(), self.payload)
        self.assertEqual([c.args[0] for c in self.sleep.call_args_list], [2, 4, 8])

    def test_retry_exhaustion(self):
        self.urlopen.side_effect = [self.http_error(503) for _ in range(5)]
        with self.assertRaises(urllib.error.HTTPError):
            self.download()
        self.assertEqual(self.urlopen.call_count, 5)
        self.assertEqual([c.args[0] for c in self.sleep.call_args_list], [2, 4, 8, 16])
        self.assertFalse(self.target.exists())

    def test_permanent_http_error_is_not_retried(self):
        self.urlopen.side_effect = self.http_error(404)
        with self.assertRaises(urllib.error.HTTPError):
            self.download()
        self.urlopen.assert_called_once()
        self.sleep.assert_not_called()
        self.assertFalse(self.target.exists())

    def test_bad_checksum_is_not_retried_or_written(self):
        self.urlopen.return_value = io.BytesIO(b'corrupted')
        with self.assertRaisesRegex(AssertionError, 'checksum mismatch'):
            self.download()
        self.urlopen.assert_called_once()
        self.sleep.assert_not_called()
        self.assertFalse(self.target.exists())
        self.assertFalse(self.target.with_suffix('.jar.part').exists())

    def test_existing_verified_file_is_reused(self):
        self.target.write_bytes(self.payload)
        self.download()
        self.urlopen.assert_not_called()

    def test_existing_corrupt_file_fails_closed(self):
        self.target.write_bytes(b'corrupted')
        with self.assertRaisesRegex(AssertionError, 'Checksum mismatch'):
            self.download()
        self.urlopen.assert_not_called()
        self.sleep.assert_not_called()


if __name__ == '__main__':
    unittest.main()
