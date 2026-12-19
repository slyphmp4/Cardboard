import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import port263_hardening as harness
import release_stack


class FabricApiTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.version = '1.2.3+26.0'
        self.lock = {'minecraft': '26.0', 'fabric_api_sha256': hashlib.sha256(b'api').hexdigest()}
        (self.root / 'gradle.properties').write_text('# fabric_version=old\n fabric_version=' + self.version)
        self.folder = self.root / 'modules-2/files-2.1/net.fabricmc.fabric-api/fabric-api' / self.version / 'hash'
        self.folder.mkdir(parents=True)
        self.jar = self.folder / f'fabric-api-{self.version}.jar'

    def resolve(self):
        return harness.fabric_api_jar(self.root, self.root, self.lock)

    def test_selects_only_the_verified_distribution(self):
        (self.folder / f'fabric-api-{self.version}-sources.jar').write_bytes(b'source')
        with self.assertRaises(FileNotFoundError):
            self.resolve()
        self.jar.write_bytes(b'wrong')
        with self.assertRaisesRegex(AssertionError, 'checksum mismatch'):
            self.resolve()
        self.jar.write_bytes(b'api')
        self.assertEqual(self.jar, self.resolve())
        other = self.folder.parent / 'other'
        other.mkdir()
        (other / self.jar.name).write_bytes(b'api')
        with self.assertRaises(FileNotFoundError):
            self.resolve()

    def test_rejects_another_minecraft_line(self):
        self.lock['minecraft'] = '26.0.1'
        with self.assertRaises(ValueError):
            self.resolve()

    def test_fixture_versions_match_the_mod(self):
        root = harness.ROOT
        properties = dict(line.strip().split('=', 1) for line in (root / 'gradle.properties').read_text().splitlines()
                          if line.strip().startswith(('fabric_version=', 'minecraft_version=')))
        self.assertEqual(properties['minecraft_version'], harness.LOCK['minecraft'])
        version = properties['fabric_version']
        for target in (root, root / 'tools/direct-client', root / 'tools/port263-fixture'):
            depends = json.loads((target / 'src/main/resources/fabric.mod.json').read_text())['depends']
            self.assertEqual(depends['fabric-api'], '>=' + version)
            # The shipped mod accepts the 26.3 patch line. The two test mods pin the base game.
            prefix = '~' if target == root else ''
            self.assertEqual(depends['minecraft'], prefix + properties['minecraft_version'])
            if target != root:
                self.assertIn('net.fabricmc.fabric-api:fabric-api:' + version, (target / 'build.gradle').read_text())

    def test_clover_stack_has_pinned_release_jars(self):
        expected = {'TAB', 'UltraPermissions', 'PlaceholderAPI', 'CloverChat', 'CloverBadges',
                    'CloverGraves', 'CloverRep', 'CloverReports', 'CloverCheck'}
        self.assertCountEqual(release_stack.PLUGINS, expected)
        for name in expected:
            item = release_stack.LOCK[name]
            self.assertRegex(item['sha256'], r'^[0-9a-f]{64}$')
            self.assertTrue(item['url'].startswith('https://') and item['url'].endswith('.jar'))
