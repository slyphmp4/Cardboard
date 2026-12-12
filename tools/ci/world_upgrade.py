"""Create, upgrade and restore a disposable modded save. No external server paths."""
import hashlib
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess

import port263_hardening as current
from port263_baseline import REVISION

ROOT = current.ROOT
BASE = ROOT / 'baseline'
RUN = ROOT / 'build/world-upgrade'
JAVA = shutil.which('java')


def fingerprint(root):
    return {str(path.relative_to(root)): hashlib.sha256(path.read_bytes()).hexdigest()
            for path in sorted(root.rglob('*')) if path.is_file()}


def exercise(directory, rcon, phase, commands):
    process, output = current.start(directory, phase, JAVA)
    try:
        for command in commands:
            current.probe(directory, rcon, command)
    finally:
        current.stop(process, output)
    current.verify_console_log(directory / f'console-{phase}.log')
    print('WORLD_PHASE_PASS', phase, flush=True)


def main():
    if subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=BASE, text=True).strip() != REVISION:
        raise AssertionError('Expected the pinned Cardboard release')
    spec = importlib.util.spec_from_file_location('reference', BASE / 'tools/ci/port263_hardening.py')
    old = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(old)
    old.write_server_properties = current.write_server_properties
    RUN.mkdir(parents=True, exist_ok=False)
    snapshot = RUN / 'original'
    previous = old.prepare(snapshot, 'stock')
    exercise(snapshot, previous, 'source-263', ['persist'])
    hashes = fingerprint(snapshot)

    restored = RUN / 'restored'
    shutil.copytree(snapshot, restored)
    if fingerprint(restored) != hashes:
        raise AssertionError('Incomplete rollback copy')
    exercise(restored, previous, 'rollback-263', ['verify-persist'])

    # Carry over only save data. Install the matching Fabric mods and plugins
    # for the new version without ever starting the original server directory again.
    upgraded = RUN / 'upgraded'
    target = current.prepare(upgraded, 'stock')
    for relative in ('audit-world', 'plugins/CardboardPort263Audit'):
        shutil.copytree(snapshot / relative, upgraded / relative)
    # The 26.3 file stores quart biomes. Measure the actual native 26.4
    # expansion on a second identical copy before comparing the Bukkit view.
    control = RUN / 'fabric-control'
    shutil.copytree(upgraded, control, ignore=shutil.ignore_patterns('Cardboard.jar', 'plugins'))
    (control / 'capture-biomes').touch()
    process, output = current.start(control, 'fabric', JAVA)
    try:
        sample = control / 'fabric-biomes.txt'
        current.wait_until(sample.exists, 60, 'Missing native biome control')
    finally:
        current.stop(process, output)
    current.verify_console_log(control / 'console-fabric.log')
    values = sample.read_text().splitlines()
    print('FABRIC_UPGRADE_BIOMES', values[0], {v: values.count(v) for v in set(values[1:])}, flush=True)
    shutil.copyfile(sample, upgraded / 'plugins/CardboardPort263Audit/fabric-biomes.txt')
    exercise(upgraded, target, 'upgrade-264', ['verify-263', 'persist'])
    exercise(upgraded, target, 'restart-264', ['verify-persist'])
    if fingerprint(snapshot) != hashes:
        raise AssertionError('Original snapshot changed during upgrade or rollback')
    (RUN / 'report.json').write_text(json.dumps({'source': REVISION, 'seed': 263264,
        'verified_files': len(hashes), 'passed': True}, indent=2))
    print('WORLD_UPGRADE_ROLLBACK_PASS', len(hashes), 'files', flush=True)


if __name__ == '__main__':
    main()
