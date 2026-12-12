"""Apply the shared tick sampler to the test plugin in a disposable 26.3 checkout."""
import importlib.util
from pathlib import Path
import shutil
import subprocess
import sys

import port263_hardening as current

REVISION = '944000d2a13f1decccb55817484567f9d0dcc230'
ROOT = Path.cwd()
FIXTURE = Path('tools/port263-fixture/src/probe/java/org/cardboardpowered/test')


def prepare():
    if ROOT == current.ROOT or ROOT.name != 'baseline':
        raise ValueError('Run this helper from an isolated baseline checkout')
    revision = subprocess.check_output(['git', 'rev-parse', 'HEAD'], text=True).strip()
    if revision != REVISION or subprocess.check_output(['git', 'status', '--porcelain']):
        raise ValueError('Expected a clean checkout of the pinned 26.3 release')
    path = ROOT / FIXTURE / 'Port263AuditPlugin.java'
    source = path.read_text()
    for anchor, addition in [
        ('private int reloadEvents;', 'private final TickSampler timings = new TickSampler();'),
        ('if (ServerRestartFixture.command(this, sender, args)) return true;',
         'if (timings.handle(this, sender, args)) return true;'),
    ]:
        if source.count(anchor) != 1:
            raise RuntimeError(f'Cannot insert timing observer at {anchor}')
        source = source.replace(anchor, anchor + '\n        ' + addition)
    shutil.copyfile(current.ROOT / FIXTURE / 'TickSampler.java', ROOT / FIXTURE / 'TickSampler.java')
    path.write_text(source)


def benchmark():
    spec = importlib.util.spec_from_file_location('reference', ROOT / 'tools/ci/port263_hardening.py')
    reference = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(reference)
    # Keep version-specific downloads, artifacts and API checks in the 26.3 harness.
    # Run both versions with identical JVM options, timing boundaries and status driver.
    reference.write_server_properties = current.write_server_properties
    reference.start = current.start
    reference.acceptance = current.acceptance
    reference.main()


if __name__ == '__main__':
    if sys.argv[1:] == ['--prepare']:
        prepare()
    else:
        benchmark()
