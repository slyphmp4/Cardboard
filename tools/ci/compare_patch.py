"""Paired, empty-world controls. Run only on the same runner after world_upgrade.py."""
import hashlib
import itertools
import json
from pathlib import Path
import re
import secrets
import shutil
import statistics
import time

import port263_hardening as harness
from world_upgrade import CONTROL, JAVA, ROOT

WORK = ROOT / 'build/patch-performance'
BASE = ROOT / 'build/world-upgrade/26.4'


def one(game, hybrid, repetition):
    source = BASE / ('original' if game == '26.4' else 'upgraded')
    profile = 'cardboard' if hybrid else 'fabric'
    folder = WORK / f'{game}-{profile}-{repetition}'
    (folder / 'mods').mkdir(parents=True, exist_ok=False)
    files = ['server.jar', 'fabric-server-launch.jar', 'mods/FabricAPI.jar']
    if hybrid:
        files.append('mods/Cardboard.jar')
    for jar in files:
        shutil.copyfile(source / jar, folder / jar)
    shutil.copyfile(CONTROL, folder / 'mods/PatchControl.jar')
    # Preload the previously downloaded libraries only. Each JVM creates
    # a new world with the same generator, seed and no gameplay plugins.
    for name in ['libraries', 'versions', 'lib']:
        if (source / name).is_dir() and (name != 'lib' or hybrid):
            shutil.copytree(source / name, folder / name)
    harness.write_server_properties(folder, secrets.token_hex(24))
    shutil.copyfile(source / 'eula.txt', folder / 'eula.txt')
    (folder / 'measure-ticks').touch()
    start = time.monotonic()
    process, output = harness.start(folder, 'measure', JAVA)
    ready = time.monotonic()
    rss = []
    try:
        until = ready + 240
        while not (folder / 'native.json').is_file():
            if process.poll() is not None or time.monotonic() > until:
                raise RuntimeError(f'Native tick observer failed in {folder.name}')
            status = Path(f'/proc/{process.pid}/status').read_text()
            rss.append(int(re.search(r'^VmRSS:\s+(\d+)', status, re.M)[1]) / 1024)
            time.sleep(0.5)
        values = json.loads((folder / 'native.json').read_text())
    finally:
        end = time.monotonic()
        harness.stop(process, output)
    elapsed = time.monotonic() - end
    log = folder / 'console-measure.log'
    harness.verify_console_log(log)
    if f'Loading Minecraft {game} with Fabric Loader ' not in log.read_text():
        raise AssertionError('Paired control started a different game')
    samples = sorted(values.pop('native_ns'))
    late = sorted(values.pop('late_native_ns'))
    if (len(samples) != 2 * values['warmup_ticks'] or not rss or min(samples) <= 0
            or values['late_warmup_ticks'] != 7 * values['warmup_ticks']
            or len(late) != 2 * len(samples) or min(late) <= 0):
        raise AssertionError('Incomplete control samples')
    pauses = re.findall(r'\bPause [^\n]*? ([\d.]+)ms', (folder / 'gc-measure.log').read_text())
    hash_jar = lambda p: hashlib.sha256(p.read_bytes()).hexdigest()
    values.update(game=game, profile=profile, repetition=repetition, startup_s=ready - start,
                  stop_s=elapsed, ticks=len(samples), late_ticks=len(late), rss_mib=statistics.median(rss[-120:]),
                  gc_count_total=len(pauses), gc_ms_total=sum(map(float, pauses)),
                  mods={p.name: hash_jar(p) for p in (folder / 'mods').glob('*.jar')})
    for p in (50, 95, 99):
        values[f'mspt_p{p}'] = samples[(len(samples) * p - 1) // 100] / 1e6
        values[f'late_mspt_p{p}'] = late[(len(late) * p - 1) // 100] / 1e6
    print('PATCH_CONTROL', folder.name, json.dumps(values), flush=True)
    return values


if __name__ == '__main__':
    order = list(itertools.product(('26.4', '26.4.1'), (False, True)))
    rows = [one(*pair, index) for index, pairs in enumerate((order, order[::-1]), start=1) for pair in pairs]
    if len({(r['jvm'], tuple(r['collectors']), r['ticks']) for r in rows}) != 1:
        raise AssertionError('Inconsistent measurement environments')
    (WORK / 'comparison.json').write_text(json.dumps(rows, indent=2))
