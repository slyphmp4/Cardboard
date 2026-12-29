"""Simulate the Ubuntu runner package step without network access or privileges."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

INSTALLER = Path(__file__).resolve().parents[1] / 'install_client_graphics.sh'


class GraphicsSetupTest(unittest.TestCase):
    def simulate(self, download, *, second=0, installed='installed'):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            commands = directory / 'commands'
            (directory / 'sudo').write_text("""#!/bin/bash
echo "$*" >> "$CALLS"
if [[ $* == 'timeout 120s apt-get --download-only '* ]]; then exit "$DOWNLOAD"; fi
for option in "$@"; do
    if [[ $option == Dir::Etc::sourcelist=* ]]; then
        path=${option#*=}
        [[ $(grep -c '^deb .*signed-by=/usr/share/keyrings/ubuntu-archive-keyring.gpg.*https://' "$path") == 3 ]] || exit 10
        if [[ $* == *--download-only* ]]; then exit "$SECOND"; fi
    fi
done
exit 0
""")
            (directory / 'dpkg-query').write_text('#!/bin/bash\necho "$INSTALLED"\n')
            for name in ('sudo', 'dpkg-query'):
                (directory / name).chmod(0o700)
            env = dict(PATH=f'{tmp}:/usr/bin:/bin', TMPDIR=tmp, CALLS=str(commands),
                       DOWNLOAD=str(download), SECOND=str(second), INSTALLED=installed)
            result = subprocess.run(['bash', str(INSTALLER)], env=env, capture_output=True, text=True)
            self.assertFalse(list(directory.glob('*.list')))
            return result.returncode, commands.read_text().splitlines()

    def test_timeout_uses_the_archive_only_for_this_install(self):
        for status, expected in ((0, 3), (124, 5)):
            code, calls = self.simulate(status)
            self.assertEqual(code, 0)
            self.assertEqual(len(calls), expected)
            self.assertIn('--no-download -y install', calls[-1])
            self.assertNotIn('timeout', calls[-1])
            self.assertEqual('Dir::Etc::sourcelist=' in calls[-1], status == 124)

    def test_other_errors_never_pass(self):
        for download, second in ((100, 0), (124, 100), (124, 124)):
            code, calls = self.simulate(download, second=second)
            self.assertEqual(code, second or download)
            self.assertFalse(any('--no-download' in cmd for cmd in calls))
        self.assertNotEqual(self.simulate(0, installed='unpacked')[0], 0)
