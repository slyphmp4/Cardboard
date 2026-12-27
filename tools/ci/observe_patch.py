"""Observe three separate copies of the old save using the same loopback guest."""
import hashlib
import json
import re
import shutil
import uuid

import direct_client as client
import port263_hardening as harness
from world_upgrade import ROOT, JAVA, CONTROL, MAP_ID, fingerprint, verify_control

BASE = ROOT / 'build/world-upgrade/26.4'


def observe(profile):
    source = BASE / 'original'
    work = BASE / ('observe-' + profile)
    stack = 'performance' if profile == 'limited-c2me' else 'stock'
    harness.prepare(work, stack)
    if stack == 'performance':
        (work / 'limited-spawns').touch()
    if profile == 'fabric':
        (work / 'mods/Cardboard.jar').unlink()
        shutil.rmtree(work / 'plugins')
    shutil.copyfile(CONTROL, work / 'mods/PatchControl.jar')
    shutil.copyfile(source / MAP_ID, work / MAP_ID)
    shutil.copytree(source / 'audit-world', work / 'audit-world')
    (work / 'observe-spawns').touch()
    guest = hashlib.md5(b'OfflinePlayer:DirectGuest', usedforsecurity=False).digest()
    whitelist = [{'name': 'DirectGuest', 'uuid': str(uuid.UUID(bytes=guest, version=3))}]
    (work / 'whitelist.json').write_text(json.dumps(whitelist))
    with (work / 'server.properties').open('a') as props:
        props.write('difficulty=hard\ngamemode=creative\nforce-gamemode=true\n')
    process, output = harness.start(work, 'observe', JAVA)
    try:
        client.wait_for_server_command_loop(work)
        observation = 'observe-fabric' if profile == 'fabric' else 'observe-cardboard'
        session = client.connect('fixture', work / 'client.log', stack=observation,
                                 phase=(work / MAP_ID).read_text().strip())
        if profile != 'fabric' and session.count('MIGRATED_MAP_CLIENT_PASS ') != 2:
            raise AssertionError('The old and custom pixels did not survive both client sessions')
    finally:
        harness.stop(process, output)
    log = work / 'console-observe.log'
    harness.verify_console_log(log, stack)
    verify_control(work, 'observe')
    lines = log.read_text().splitlines()
    if stack == 'performance':
        opens = 0
        closed = False
        for line in lines:
            if 'SPAWN_CLOSED' in line:
                closed = True
            if 'SPAWN_REOPENED' in line:
                closed = False
                opens += 1
            if 'SPAWN_OBSERVED ' in line and (closed or int(re.search(r'tick=(\d+)', line)[1]) % 3):
                raise AssertionError('Monster arrived outside the configured window: ' + line)
        if opens != 2:
            raise AssertionError('Missing spawn limit transition')
    surfaces = []
    for visit, old in [(1, 'true'), (2, 'false')]:
        marker = f'MAP_SURFACE_PASS round={visit} colors='
        colors, = [line.split(marker)[1] for line in lines if marker in line]
        surfaces.append(colors)
        print('MAP_SURFACE_PASS', profile, visit, colors, flush=True)
        prefix = f'SPAWN_OBSERVED round={visit} old={old} '
        seen = [line for line in lines if prefix in line]
        if not seen:
            raise AssertionError(f'No non-slime hostile arrival in {profile} round {visit}')
        print('SPAWN_CONTROL_PASS', profile, visit, len(seen), seen[0], flush=True)
    if profile != 'fabric':
        accepted = {line.split(' id=')[-1] for line in lines if 'SPAWN_OBSERVED ' in line}
        events = {line.split(' id=')[-1] for line in lines if 'NATURAL_BUKKIT ' in line}
        print('NATURAL_EVENT_COVERAGE', profile, len(events & accepted), 'of', len(accepted), flush=True)
        print('MIGRATED_MAP_CLIENT_PASS sessions=2', flush=True)
    return surfaces


if __name__ == '__main__':
    expected = fingerprint(BASE / 'original')
    mods = client.CLIENT / 'run-fixture/mods'
    mods.mkdir(parents=True, exist_ok=False)
    shutil.copyfile(client.FIXTURES / 'cardboard-port263-fixture-1.0.0.jar', mods / 'fixture.jar')
    control = observe('fabric')
    for name in ('cardboard', 'limited-c2me'):
        if observe(name) != control:
            raise AssertionError(f'Native surface color changes differ from Fabric in {name}')
    if fingerprint(BASE / 'original') != expected:
        raise AssertionError('Guest observations modified the old backup')
