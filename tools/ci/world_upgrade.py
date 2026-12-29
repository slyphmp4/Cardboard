"""Create, upgrade and restore a disposable modded save. No external server paths."""
import hashlib
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess

import port263_hardening as current
from port263_baseline import REVISION as RELEASE_263

RELEASE_264 = "4e40fd48931e12a1f0c49d592635f71b18cde581"

ROOT = current.ROOT
CONTROL = ROOT / 'tools/port263-fixture/build/libs/PatchControl.jar'
MAP_ID = 'migration-map-id.txt'
JAVA = shutil.which('java')


def fingerprint(root):
    return {str(path.relative_to(root)): hashlib.sha256(path.read_bytes()).hexdigest()
            for path in sorted(root.rglob('*')) if path.is_file()}


def wait_for_rain(directory, phase):
    preparing = (directory / 'prepare-old-map').exists()
    if preparing or (directory / 'check-patch').exists():
        marker = 'PATCH_SOURCE_LIGHT_PASS' if preparing else 'PATCH_RAIN_PASS'
        log = directory / f'console-{phase}.log'

        def checked():
            output = log.read_text(errors='replace')
            if 'AssertionError' in output or 'Encountered an unexpected exception' in output:
                raise AssertionError(f'Weather control failed on {phase}\n' + '\n'.join(output.splitlines()[-40:]))
            return marker in output

        current.wait_until(checked, 45, f'Server did not confirm {marker}')
        for line in log.read_text(errors='replace').splitlines():
            if 'PATCH_WEATHER ' in line:
                print(phase, line, flush=True)


def verify_control(directory, phase):
    if not (directory / 'mods/PatchControl.jar').exists():
        return
    log = (directory / f'console-{phase}.log').read_text(errors='replace')
    number = int((directory / MAP_ID).read_text())
    if log.count(f'PATCH_MAP_PASS id={number} pixel=37') != 1:
        raise AssertionError(f'Native map check missing on {phase}')
    if (directory / 'check-patch').exists() and log.count('PATCH_RAIN_PASS old=2 new=2') != 1:
        raise AssertionError(f'Precipitation check missing on {phase}')
    print('MAP_CONTROL_PASS', phase, number, flush=True)


def exercise(directory, rcon, phase, commands):
    process, output = current.start(directory, phase, JAVA)
    try:
        wait_for_rain(directory, phase)
        for command in commands:
            current.probe(directory, rcon, command)
    finally:
        current.stop(process, output)
    current.verify_console_log(directory / f'console-{phase}.log')
    verify_control(directory, phase)
    print('WORLD_PHASE_PASS', phase, flush=True)


def upgrade(base, revision, source):
    run = ROOT / 'build/world-upgrade' / source
    if subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=base, text=True).strip() != revision:
        raise AssertionError('Expected the pinned Cardboard release')
    spec = importlib.util.spec_from_file_location('reference', base / 'tools/ci/port263_hardening.py')
    old = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(old)
    old.write_server_properties = current.write_server_properties
    run.mkdir(parents=True, exist_ok=False)
    snapshot = run / 'original'
    previous = old.prepare(snapshot, 'stock')
    if revision == RELEASE_264:
        shutil.copyfile(CONTROL, snapshot / 'mods/PatchControl.jar')
        (snapshot / 'prepare-old-map').touch()
    exercise(snapshot, previous, f'source-{source}', ['persist'])
    (snapshot / 'prepare-old-map').unlink(missing_ok=True)
    hashes = fingerprint(snapshot)

    restored = run / 'restored'
    shutil.copytree(snapshot, restored)
    if fingerprint(restored) != hashes:
        raise AssertionError('Incomplete rollback copy')
    exercise(restored, previous, f'rollback-{source}', ['verify-persist'])

    # Carry over only save data. Install the matching Fabric mods and plugins
    # for the new version without ever starting the original server directory again.
    upgraded = run / 'upgraded'
    target = current.prepare(upgraded, 'stock')
    if revision == RELEASE_264:
        shutil.copyfile(CONTROL, upgraded / 'mods/PatchControl.jar')
        shutil.copyfile(snapshot / MAP_ID, upgraded / MAP_ID)
        (upgraded / 'check-patch').touch()
    for relative in ('audit-world', 'plugins/CardboardPort263Audit'):
        shutil.copytree(snapshot / relative, upgraded / relative)
    # Sample old and fresh columns on two independent copies. The 26.3
    # source also needs a control for the expansion of quart biomes.
    (upgraded / 'capture-heightmaps').touch()
    control = run / 'fabric-control'
    shutil.copytree(upgraded, control, ignore=shutil.ignore_patterns('Cardboard.jar', 'plugins'))
    (control / 'capture-biomes').touch()
    process, output = current.start(control, 'fabric', JAVA)
    try:
        wait_for_rain(control, 'fabric')
        sample = control / 'fabric-biomes.txt'
        current.wait_until(sample.exists, 60, 'Missing native biome control')
    finally:
        current.stop(process, output)
    current.verify_console_log(control / 'console-fabric.log')
    verify_control(control, 'fabric')
    values = sample.read_text().splitlines()
    print('FABRIC_UPGRADE_BIOMES', values[0], {v: values.count(v) for v in set(values[1:])}, flush=True)
    shutil.copyfile(sample, upgraded / 'plugins/CardboardPort263Audit/fabric-biomes.txt')
    verify = 'verify-263' if revision == RELEASE_263 else 'verify-persist'
    for phase, commands in [('upgrade', [verify, 'persist']), ('restart', ['verify-persist'])]:
        exercise(upgraded, target, phase, commands)
        control_data = (control / 'heightmaps.txt').read_text()
        if not control_data.strip() or (upgraded / 'heightmaps.txt').read_text() != control_data:
            raise AssertionError(f'Native heightmap mismatch on {phase} of {source}')
        (upgraded / 'heightmaps.txt').rename(upgraded / f'{phase}-heightmaps.txt')
    if fingerprint(snapshot) != hashes:
        raise AssertionError('Original snapshot changed during upgrade or rollback')
    (run / 'report.json').write_text(json.dumps({'source': revision, 'seed': 263264,
        'verified_files': len(hashes), 'passed': True}, indent=2))
    print('WORLD_UPGRADE_ROLLBACK_PASS', len(hashes), 'files', flush=True)


if __name__ == '__main__':
    upgrade(ROOT / 'previous/baseline', RELEASE_263, '26.3')
    upgrade(ROOT / 'previous', RELEASE_264, '26.4')
