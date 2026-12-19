"""Loopback-only release tests. Never read or modify an installed server."""
import asyncio
from contextlib import contextmanager, nullcontext
import json
from pathlib import Path
import shutil
import subprocess
import sys
import time

import direct_client as client
import port263_hardening as harness

LOCK = json.loads(Path(__file__).with_name('release-stack.lock.json').read_text())
PLUGINS = ('CloverChat', 'CloverBadges', 'CloverReports', 'CloverRep', 'CloverGraves',
           'CloverCheck', 'PlaceholderAPI', 'TAB', 'UltraPermissions')


def install(folder, name, *, fixture=None):
    folder.mkdir(exist_ok=True)
    artifact = LOCK[fixture or name]
    jar = folder / (name + '.jar')
    harness.download(artifact['url'], jar, 'sha256', artifact['sha256'])
    print('INSTALLED', name, artifact['sha256'], flush=True)


@contextmanager
def velocity(root, phase):
    proxy = root / 'proxy'
    install(proxy, 'Velocity')
    (proxy / 'velocity.toml').write_text('''config-version = "2.9"
bind = "127.0.0.1:25589"
online-mode = false
force-key-authentication = false
player-info-forwarding-mode = "LEGACY"
[servers]
cardboard = "127.0.0.1:25591"
try = ["cardboard"]
[forced-hosts]
[advanced]
login-ratelimit = 0
announce-proxy-commands = false
''')
    log = root / f'proxy-{phase}.log'
    with log.open('w') as stream:
        process = subprocess.Popen(['java', '-Xmx512M', '-jar', 'Velocity.jar'], cwd=proxy,
                                   stdin=subprocess.PIPE, stdout=stream, stderr=subprocess.STDOUT, text=True)
        try:
            def ready():
                if process.poll() is not None:
                    raise RuntimeError('Proxy exited during startup')
                return 'Done (' in log.read_text(errors='replace')
            harness.wait_until(ready, 60, 'Velocity startup timeout')
            yield
        finally:
            if process.poll() is None:
                try:
                    process.communicate('shutdown\n', timeout=20)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()
                    raise
    if process.returncode:
        raise RuntimeError(f'Velocity exit status {process.returncode}')
    harness.verify_console_log(log)
    expected = 3 if phase == 'initial' else 2
    if log.read_text(errors='replace').count('DirectGuest -> cardboard has connected') != expected:
        raise AssertionError(f'Expected {expected} backend connection attempts through Velocity')


def run(root, profile):
    legacy_graves = profile == 'clover-graves-2.2'
    if legacy_graves:
        profile = 'clover'
    launcher = client.provision(root, 'cardboard')
    (root / 'plugins').mkdir(exist_ok=True)
    shutil.copyfile(client.FIXTURES / 'CardboardReleaseProbe.jar', root / 'plugins/CardboardReleaseProbe.jar')
    args = ['-Dcardboard.testStack=' + profile]
    if profile == 'clover':
        for name in PLUGINS:
            fixture = 'CloverGraves-2.2' if legacy_graves and name == 'CloverGraves' else name
            install(root / 'plugins', name, fixture=fixture)
        if legacy_graves:
            args.append('-Dcardboard.legacyGraves=true')
        args.append('-Dclovergraves.compatTest=true')
    elif profile == 'velocity':
        properties = root / 'server.properties'
        properties.write_text(properties.read_text().replace('server-port=25589', 'server-port=25591'))
        (root / 'spigot.yml').write_text('config-version: 12\nsettings:\n  bungeecord: true\n')
    elif profile != 'stock':
        raise ValueError(profile)
    for phase in ('initial', 'restart'):
        console = root / ('console-' + phase + '.log')
        phase_args = args + ['-Dcardboard.testRestart=' + str(phase == 'restart').lower()]
        server, output = harness.start(root, phase, shutil.which('java'), launcher, jvm_args=phase_args)
        try:
            time.sleep(5)
            log = console.read_text(errors='replace')
            if profile == 'clover':
                for name in PLUGINS:
                    if log.count(f'Enabling {name} v') != 1:
                        raise AssertionError(f'Expected one enable for {name}')
                if 'is not supported.' in log or 'Unknown server version' in log:
                    raise AssertionError('Plugin rejected this server version')
                marker = ('CLOVERGRAVES_CARDBOARD_26_3_SELFTEST_PASS' if legacy_graves
                          else 'CLOVERGRAVES_COMPAT_SELFTEST_PASS')
                if log.count(marker) != 1:
                    raise AssertionError('CloverGraves lifecycle probe failed')
            harness.verify_console_log(console)
            with velocity(root, phase) if profile == 'velocity' else nullcontext():
                if profile != 'velocity':
                    asyncio.run(asyncio.wait_for(client.ping(), 12))
                session = client.connect('cardboard', root / f'client-{phase}.log', stack=profile, phase=phase)
                if profile == 'clover':
                    for round_id in (1, 2):
                        if sum('[CHAT]' in line and f'ReleaseGuest{round_id}' in line for line in session.splitlines()) != 1:
                            raise AssertionError(f'Expected one chat delivery for round {round_id}')
            harness.wait_until(lambda: console.read_text(errors='replace').count('STACK_QUIT round=') == 2,
                               10, 'Missing guest disconnects')
            log = console.read_text(errors='replace')
            if sum('DirectGuest' in line and 'logged in with entity id' in line for line in log.splitlines()) != 2:
                raise AssertionError('Missing guest connections')
            if phase == 'initial' and profile == 'velocity':
                if log.count('STACK_DENIED_ONCE') != 1 or session.count('STACK_REJECTED') != 1:
                    raise AssertionError('Expected exactly one guest rejection before joining through Velocity')
            if sum('[Server thread/INFO]: DirectGuest lost connection:' in line for line in log.splitlines()) != 2:
                raise AssertionError('Expected exactly two clean guest disconnects')
            if 'Timed out' in log or 'handleDisconnection() called twice' in log:
                raise AssertionError('Guest session did not close cleanly')
            if log.count('STACK_JOIN ') != 2:
                raise AssertionError('Expected exactly two guest join events')
            for n in (1, 2):
                for marker in ('STACK_STATE_PASS', 'STACK_QUIT'):
                    if log.count(f'{marker} round={n}') != 1:
                        raise AssertionError(f'Expected exactly one {marker} in round {n}')
            expected = 2 if profile == 'stock' else int(profile == 'clover' and phase == 'initial')
            if profile == 'stock' and phase == 'restart' and log.count('STACK_DEFAULT_DROPS_PASS') != 2:
                raise AssertionError('Expected keepInventory on and off to match vanilla defaults')
            if log.count('STACK_DEATH round=') != expected or log.count('STACK_RESPAWN round=') != expected:
                raise AssertionError('Unexpected number of death/respawn events')
            if profile == 'clover' and phase == 'restart' and log.count('STACK_GRAVE_RECOVERED') != 1:
                raise AssertionError('Expected exactly one grave recovery')
            for line in log.splitlines():
                if 'STACK_' in line:
                    print(line, flush=True)
        finally:
            harness.stop(server, output)
        harness.verify_console_log(console)
        if profile == 'clover':
            stopped = console.read_text(errors='replace')
            for name in PLUGINS:
                if stopped.count(f'Disabling {name} v') != 1:
                    raise AssertionError(f'Expected one disable for {name}')
        print('RELEASE_STACK_PASS', profile, phase, flush=True)


if __name__ == '__main__':
    name = sys.argv[1]
    work = harness.ROOT / 'build/release-stack' / name
    try:
        run(work, name)
    except Exception:
        for path in work.glob('*.log'):
            if not path.name.startswith('gc-'):
                print(path.name, '\n'.join(path.read_text(errors='replace').splitlines()[-155:]), flush=True)
        raise
