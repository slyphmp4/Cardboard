"""Verify the cold-start control matrix without starting a game server."""
from collections import Counter
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import release_stack as stack


class GenerationControlsTest(unittest.TestCase):
    def test_isolated_versions_and_all_trials_after_failure(self):
        counts = Counter()
        pins = stack.harness.LOCK['terrain_control_26_4']

        def provision(root, profile):
            (root / 'mods').mkdir(parents=True)
            for name in ['eula.txt', 'whitelist.json', 'server.properties']:
                (root / name).touch()
            for path in pins:
                (root / path).write_text('patch')
            return 'fabric-server-launch.jar'

        def download(url, target, algorithm, digest):
            target.write_text(digest)

        def observe(folder, launcher, all_mods, expected, profile, game):
            for path, pin in pins.items():
                if path == 'mods/Cardboard.jar' and profile == 'fabric':
                    self.assertFalse((folder / path).exists())
                else:
                    self.assertEqual((folder / path).read_text(), pin['sha256'] if game == '26.4' else 'patch')
            self.assertEqual(len(list((folder / 'mods').glob('*.jar'))), len(expected) + 1 + (profile == 'cardboard'))
            self.assertFalse((folder / 'audit-world').exists())
            (folder / 'audit-world').mkdir()
            counts[game, profile] += 1
            if sum(counts.values()) == 1:
                raise RuntimeError('first launch failed')

        with tempfile.TemporaryDirectory() as tmp, redirect_stdout(StringIO()), \
                patch.object(stack.client, 'provision', provision), patch.object(stack.harness, 'download', download), \
                patch.object(stack, 'cold_start', observe), self.assertRaisesRegex(AssertionError, 'first launch failed'):
            stack.generation_controls(Path(tmp) / 'hybrid-control')
        for profile in ('fabric', 'cardboard'):
            self.assertEqual(counts['26.4', profile], 3)
            self.assertEqual(counts['26.4.1', profile], 9)
