"""Paired, empty-world controls. Run only on the same runner after world_upgrade.py."""
import hashlib
import itertools
import json
import math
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


def measure_window(folder, process, name, deadline):
    rss = []
    path = folder / (name + '.json')
    while not path.is_file():
        if process.poll() is not None or time.monotonic() > deadline:
            raise RuntimeError(f'{name} tick observer failed in {folder.name}')
        status = Path(f'/proc/{process.pid}/status').read_text()
        rss.append(int(re.search(r'^VmRSS:\s+(\d+)', status, re.M)[1]) / 1024)
        time.sleep(0.5)
    if not rss:
        raise AssertionError(f'No RSS samples for {name} in {folder.name}')
    # Last minute when idle, final 25 seconds of the 30-second loaded sample.
    limit = 120 if name == 'native' else 50
    return json.loads(path.read_text()), statistics.median(rss[-limit:])


def summarize(values):
    for prefix, warmup, count in (('', 300, 600), ('late_', 2100, 1200), ('loaded_', 300, 600)):
        samples = sorted(values.pop(prefix + 'native_ns'))
        if (len(samples) != count or values[prefix + 'warmup_ticks'] != warmup
                or not all(isinstance(t, int) and t > 0 for t in samples)):
            raise AssertionError('Incomplete control samples')
        for field in ('tps', 'cpu_cores', 'server_cpu_us_per_tick', 'allocated_bytes_per_tick'):
            value = values[prefix + field]
            if not (math.isfinite(value) and value > 0):
                raise AssertionError(f'Invalid {prefix}{field}')
        values[prefix + 'ticks'] = count
        for p in (50, 95, 99):
            values[f'{prefix}mspt_p{p}'] = samples[(count * p - 1) // 100] / 1e6
    batches = values['warm_generation_16_ms']
    if len(batches) != 6 or not all(math.isfinite(t) and t > 0 for t in batches):
        raise AssertionError('Incomplete warm generation measurements')
    values['median_warm_generation_16_ms'] = statistics.median(batches)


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
    try:
        values, rss = measure_window(folder, process, 'native', ready + 240)
        loaded, loaded_rss = measure_window(folder, process, 'loaded', time.monotonic() + 90)
        if values.keys() & loaded.keys():
            raise AssertionError('Overlapping idle and loaded observations')
        values.update(loaded)
    finally:
        end = time.monotonic()
        harness.stop(process, output)
    elapsed = time.monotonic() - end
    log = folder / 'console-measure.log'
    harness.verify_console_log(log)
    if f'Loading Minecraft {game} with Fabric Loader ' not in log.read_text():
        raise AssertionError('Paired control started a different game')
    summarize(values)
    pauses = re.findall(r'\bPause [^\n]*? ([\d.]+)ms', (folder / 'gc-measure.log').read_text())
    hash_jar = lambda p: hashlib.sha256(p.read_bytes()).hexdigest()
    values.update(game=game, profile=profile, repetition=repetition, startup_s=ready - start,
                  stop_s=elapsed, rss_mib=rss, loaded_rss_mib=loaded_rss,
                  gc_count_total=len(pauses), gc_ms_total=sum(map(float, pauses)),
                  mods={p.name: hash_jar(p) for p in (folder / 'mods').glob('*.jar')})
    print('PATCH_CONTROL', folder.name, json.dumps(values), flush=True)
    return values


if __name__ == '__main__':
    model = re.search(r'^model name\s*:\s*(.+)$', Path('/proc/cpuinfo').read_text(), re.M)
    if model:
        print('PATCH_CPU', model[1], flush=True)
    order = list(itertools.product(('26.4', '26.4.1'), (False, True)))
    rows = [one(*pair, index) for index, pairs in enumerate((order, order[::-1]), start=1) for pair in pairs]
    if len({(r['jvm'], tuple(r['collectors']), r['ticks']) for r in rows}) != 1:
        raise AssertionError('Inconsistent measurement environments')
    (WORK / 'comparison.json').write_text(json.dumps(rows, indent=2))
