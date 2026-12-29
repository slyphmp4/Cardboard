"""Verify the cold-start control matrix without starting a game server."""
from collections import Counter
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from types import SimpleNamespace
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import release_stack as stack


class GenerationControlsTest(unittest.TestCase):
    def test_terrain_probe_must_finish_before_shutdown(self):
        with tempfile.TemporaryDirectory() as tmp:
            console = Path(tmp) / 'console.log'
            server = SimpleNamespace(poll=lambda: None)
            console.write_text('Done (5s)!\n')
            self.assertFalse(stack.terrain_ready(console, server))
            console.write_text('TERRALITH_PROBE_PASS biome=terralith:cave/caves\n')
            self.assertTrue(stack.terrain_ready(console, server))
            with self.assertRaises(AssertionError):
                stack.terrain_ready(console, SimpleNamespace(poll=lambda: 0))
            console.write_text('TERRALITH_PROBE_FAIL template verification\n')
            with self.assertRaises(AssertionError):
                stack.terrain_ready(console, server)

    def test_control_dumps_before_cardboard_halts(self):
        order = []

        def capture(command, **kwargs):
            self.assertEqual(command[:4], ['jcmd', '123', 'JFR.dump', 'name=Generation'])
            self.assertEqual(command[4], 'filename=' + str((folder / 'ready.jfr').resolve()))
            (folder / 'ready.jfr').write_bytes(b'live snapshot')
            order.append('dump')

        def stop(*args):
            (folder / 'generation.jfr').touch()
            order.append('halt')

        with tempfile.TemporaryDirectory() as tmp, redirect_stdout(StringIO()) as output, \
                patch.object(stack.harness, 'start', return_value=(SimpleNamespace(pid=123), None)), \
                patch.object(stack.client, 'wait_for_server_command_loop', side_effect=lambda _: order.append('ready')), \
                patch.object(stack.harness, 'stop', stop), patch.object(stack.subprocess, 'run', capture), \
                patch.object(stack.subprocess, 'check_output', return_value='thread = "Cardboard Terralith templates"') as read:
            folder = Path(tmp)
            (folder / 'audit-world').mkdir()
            (folder / 'audit-world/level.dat').touch()
            (folder / 'console-generation.log').write_text(
                'Loading Minecraft 26.4.1 with Fabric Loader 0.20.1\n- cardboard test\n- terralith test\n')
            stack.cold_start(folder, 'launcher', {'terralith'}, {'terralith'}, 'cardboard', '26.4.1')
            self.assertEqual(order, ['ready', 'dump', 'halt'])
            self.assertEqual(read.call_args.args[0][-1], str(folder / 'ready.jfr'))
            self.assertIn('TERRALITH_LOADER_ACTIVE', output.getvalue())
            read.return_value = 'thread = "Worker-Main-1"'
            with self.assertRaisesRegex(AssertionError, 'Wrong terrain loader activity'):
                stack.cold_start(folder, 'launcher', {'terralith'}, {'terralith'}, 'cardboard', '26.4.1')

    def test_terrain_stress_preserves_failed_trial_and_starts_fresh(self):
        counts = Counter()
        inspected = set()
        files = {mod['name'].split()[0].lower(): mod['file']
                 for mod in stack.harness.LOCK['hybrid'] + stack.harness.LOCK['performance']}

        def provision(root, profile):
            (root / 'mods').mkdir(parents=True)
            (root / 'server.properties').write_text('level-type=minecraft:flat\nlevel-seed=263264\n')
            return 'test-launcher'

        def observe(folder, launcher, expected, inspect):
            properties = (folder / 'server.properties').read_text()
            self.assertIn('level-type=minecraft:normal\n', properties)
            self.assertEqual(properties.count('level-seed='), 1)
            self.assertEqual({name for name, file in files.items() if (folder / 'mods' / file).exists()}, expected)
            self.assertTrue({'terralith', 'lithostitched'} <= expected)
            (folder / 'audit-world').mkdir()
            key = frozenset(expected)
            counts[key] += 1
            if inspect:
                inspected.add(key)
            if sum(counts.values()) == 1:
                raise RuntimeError('failed cold start')

        with tempfile.TemporaryDirectory() as tmp, redirect_stdout(StringIO()), \
                patch.object(stack.client, 'provision', provision), \
                patch.object(stack.harness, 'download', lambda url, target, *args: target.touch()), \
                patch.object(stack, 'terrain_trial', observe), self.assertRaisesRegex(AssertionError, 'failed cold start'):
            stack.terrain_stress(Path(tmp) / 'terrain-stress')
        self.assertEqual(len(inspected), 3)
        self.assertEqual(counts, {frozenset(files): 8, frozenset(files) - {'c2me'}: 8,
                                  frozenset({'terralith', 'lithostitched'}): 8})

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
                patch.dict(stack.os.environ, {'GITHUB_STEP_SUMMARY': ''}), \
                patch.object(stack.client, 'provision', provision), patch.object(stack.harness, 'download', download), \
                patch.object(stack, 'cold_start', observe), self.assertRaisesRegex(AssertionError, 'first launch failed'):
            stack.generation_controls(Path(tmp) / 'hybrid-control')
        for profile in ('fabric', 'cardboard'):
            self.assertEqual(counts['26.4', profile], 3)
            self.assertEqual(counts['26.4.1', profile], 9)
