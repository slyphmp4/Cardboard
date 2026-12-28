"""Loopback-only release tests. Never read or modify an installed server."""
import asyncio
from contextlib import contextmanager, nullcontext
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import zipfile

import direct_client as client
import port263_hardening as harness
import terrain_control

LOCK = json.loads(Path(__file__).with_name('release-stack.lock.json').read_text())
PLUGINS = ('CloverChat', 'CloverBadges', 'CloverReports', 'CloverRep', 'CloverGraves',
           'CloverCheck', 'PlaceholderAPI', 'TAB', 'UltraPermissions')


def verify_tab_archive(archive):
    artifact = LOCK['TAB']
    if hashlib.sha256(Path(archive).read_bytes()).hexdigest() != artifact['sha256']:
        raise AssertionError('TAB archive SHA-256 mismatch')
    with zipfile.ZipFile(archive) as build:
        if build.namelist().count(artifact['jar']) != 1:
            raise AssertionError('Expected exactly one pinned TAB Bukkit JAR')
        payload = build.read(artifact['jar'])
    if hashlib.sha256(payload).hexdigest() != artifact['jar_sha256']:
        raise AssertionError('TAB Bukkit JAR SHA-256 mismatch')
    return payload


def fetch_tab_archive(archive):
    """Fetch the exact official artifact, with a checksum-pinned public mirror as fallback."""
    archive = Path(archive)
    archive.parent.mkdir(parents=True, exist_ok=True)
    artifact = LOCK['TAB']
    expected = f"https://api.github.com/repos/NEZNAMY/TAB/actions/artifacts/{int(artifact['artifact_id'])}/zip"
    if artifact['url'] != expected:
        raise AssertionError('Refusing to send credentials to an unexpected artifact URL')
    if archive.exists():
        verify_tab_archive(archive)
        return
    temporary = archive.with_suffix(archive.suffix + '.part')
    token = os.environ.get('TAB_ARTIFACT_TOKEN', '')
    # curl strips Authorization on cross-host redirects; never use --location-trusted.
    # Supply the header through stdin so neither the command nor its exception contains a token.
    config = f'header = "Authorization: Bearer {token}"\n' if token else ''
    try:
        try:
            subprocess.run(['curl', '--config', '-', '--fail', '--silent', '--show-error',
                            '--location', '--proto', '=https', '--proto-redir', '=https',
                            '--connect-timeout', '15', '--max-time', '120',
                            '--retry', '2', '--retry-max-time', '120',
                            '--header', 'Accept: application/vnd.github+json',
                            '--output', str(temporary), expected],
                           input=config, text=True, check=True)
        except subprocess.CalledProcessError:
            temporary.unlink(missing_ok=True)
            print('Official TAB artifact download unavailable with runner credentials; trying pinned mirror',
                  file=sys.stderr, flush=True)
            harness.download(artifact['fallback_url'], temporary, 'sha256', artifact['sha256'])
        # Integrity failures do not fall back or get retried.
        verify_tab_archive(temporary)
        temporary.replace(archive)
    finally:
        temporary.unlink(missing_ok=True)
    print('Verified TAB artifact', artifact['artifact_id'], artifact['sha256'], flush=True)


def fetch_tab_fixture(target):
    """Prefetch the locked distribution without sending credentials to a release URL."""
    target = Path(target)
    artifact = LOCK['TAB']
    if 'artifact_id' in artifact:
        fetch_tab_archive(target)
    else:
        target.parent.mkdir(parents=True, exist_ok=True)
        harness.download(artifact['url'], target, 'sha256', artifact['sha256'])


def install(folder, name, *, fixture=None):
    folder.mkdir(exist_ok=True)
    artifact = LOCK[fixture or name]
    jar = folder / (name + '.jar')
    if name == 'TAB':
        supplied = os.environ.get('TAB_ARTIFACT_PATH')
        if 'artifact_id' in artifact:
            archive = Path(supplied) if supplied else folder.parent / 'tab-build.zip'
            if not supplied:
                fetch_tab_fixture(archive)
            payload = verify_tab_archive(archive)
            print('TAB build', artifact['commit'], artifact['jar'], flush=True)
            jar.write_bytes(payload)
        elif supplied:
            payload = Path(supplied).read_bytes()
            if hashlib.sha256(payload).hexdigest() != artifact['sha256']:
                raise AssertionError('TAB release SHA-256 mismatch')
            jar.write_bytes(payload)
        else:
            fetch_tab_fixture(jar)
    else:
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


def provision_hybrid(root, with_c2me):
    # Identical generator, seed, Bukkit stack and mods on both sides.
    properties = root / 'server.properties'
    lines = [line for line in properties.read_text().splitlines()
             if not line.startswith(('level-type=', 'generator-settings='))]
    properties.write_text('\n'.join(lines + ['level-type=minecraft:normal', '']))
    mods = list(harness.LOCK['hybrid'])
    mods.extend(mod for mod in harness.LOCK['performance']
                if with_c2me or not mod['name'].startswith('C2ME'))
    for mod in mods:
        harness.download(mod['url'], root / 'mods' / mod['file'], 'sha512', mod['sha512'])
        print('HYBRID_MOD', mod['name'], mod['version'], mod['sha512'], flush=True)
    return {mod['name'].split()[0].lower() for mod in mods}


def check_hybrid_mods(log, expected, with_c2me):
    loaded = {line.split()[1] for line in log.splitlines()
              if line.strip().startswith('- ') and len(line.split()) >= 3}
    if expected - loaded or ('c2me' in loaded) != with_c2me:
        raise AssertionError(f'Hybrid mods missing or wrong C2ME profile: {expected - loaded}')
    return loaded


def generation_errors(folder):
    """Keep the original worker exceptions when the delayed crash is hidden by a missing chunk."""
    recording = next((p for p in (folder / 'failure.jfr', folder / 'ready.jfr', folder / 'generation.jfr')
                      if p.is_file() and p.stat().st_size), None)
    if recording is None:
        return
    try:
        # Only the filtered stacks are uploaded. Recordings and unrelated exceptions stay local.
        with (folder / 'events.txt').open('w+') as raw, (folder / 'worldgen-errors.log').open('w') as log:
            subprocess.run(['jfr', 'print', '--events', 'jdk.JavaExceptionThrow', '--stack-depth', '128',
                            str(recording)], stdout=raw, timeout=60, check=True)
            raw.seek(0)
            return terrain_control.record_worker_errors(raw, log)
    except (OSError, subprocess.SubprocessError) as error:
        print(f'Could not decode generation recording: {error}', flush=True)
    finally:
        (folder / 'events.txt').unlink(missing_ok=True)


def cold_start(folder, launcher, all_mods, expected, profile, game):
    recording = ('-XX:StartFlightRecording=name=Generation,settings=none,+jdk.JavaExceptionThrow#enabled=true,'
                 '+jdk.JavaExceptionThrow#stackTrace=true,+jdk.ThreadStart#enabled=true,maxsize=32m,'
                 'filename=generation.jfr,dumponexit=true')
    server, output = harness.start(folder, 'generation', shutil.which('java'), launcher,
                                   jvm_args=['-XX:FlightRecorderOptions=stackdepth=128', recording])
    try:
        client.wait_for_server_command_loop(folder)
        # A normal server stop can halt the JVM before its JFR exit hook writes data.
        # Capture a complete snapshot while the VM is alive, after spawn is ready.
        snapshot = folder / 'ready.jfr'
        subprocess.run(['jcmd', str(server.pid), 'JFR.dump', 'name=Generation',
                        'filename=' + str(snapshot.resolve())], timeout=15, check=True)
        if not snapshot.is_file() or not snapshot.stat().st_size:
            raise AssertionError('Empty live generation recording')
    finally:
        harness.stop(server, output)
    log = folder / 'console-generation.log'
    harness.verify_console_log(log)
    text = log.read_text(errors='replace')
    if f'Loading Minecraft {game} with Fabric Loader ' not in text:
        raise AssertionError(f'Wrong Minecraft version in {folder.name}')
    loaded = check_hybrid_mods(text, expected, False)
    if (loaded & all_mods) != expected or ('cardboard' in loaded) != (profile == 'cardboard'):
        raise AssertionError('Incorrect generation profile')
    if not (folder / 'audit-world/level.dat').is_file():
        raise AssertionError('No saved world')
    threads = subprocess.check_output(['jfr', 'print', '--events', 'jdk.ThreadStart', str(snapshot)],
                                      text=True, timeout=30)
    isolated = 'thread = "Cardboard Terralith templates"' in threads
    # This pinned seed requests cold templates on each of the two terrain stacks.
    required = game == harness.LOCK['minecraft'] and profile == 'cardboard' and 'terralith' in expected
    if isolated != required:
        raise AssertionError(f'Wrong terrain loader activity in {folder.name}: expected={required}, active={isolated}')
    if isolated:
        print('TERRALITH_LOADER_ACTIVE', folder.name, flush=True)


def generation_controls(root):
    """Isolate early world generation from Bukkit plugins and the C2ME scheduler."""
    launcher = client.provision(root, 'cardboard')
    all_mods = provision_hybrid(root, False)
    files = {mod['name'].split()[0].lower(): mod['file']
             for mod in harness.LOCK['hybrid'] + harness.LOCK['performance']}
    # Only the two terrain mods are shared across both versions. Never copy a save.
    previous = root.with_name(root.name + '-26.4')
    (previous / 'mods').mkdir(parents=True)
    for path in ('server.properties', 'eula.txt', 'whitelist.json'):
        shutil.copyfile(root / path, previous / path)
    for path, pin in harness.LOCK['terrain_control_26_4'].items():
        harness.download(pin['url'], previous / path, 'sha256', pin['sha256'])
    terrain = {'terralith', 'lithostitched'}
    for mod in terrain:
        shutil.copyfile(root / 'mods' / files[mod], previous / 'mods' / files[mod])
    stacks = {
        'full': (root, all_mods),
        'without-terralith': (root, all_mods - {'terralith'}),
        'terrain-only': (root, terrain),
        'terrain-26.4': (previous, terrain),
    }
    failures = []
    known = []
    passed = 0
    for trial, pair in enumerate((('fabric', 'cardboard'), ('cardboard', 'fabric'), ('fabric', 'cardboard')), 1):
        for stack, (source, expected) in stacks.items():
            game = '26.4' if source == previous else harness.LOCK['minecraft']
            available = terrain if source == previous else all_mods
            for profile in pair:
                # A fresh copy retains the same seed and default worker settings.
                folder = root.with_name(f'{root.name}-{trial}-{stack}-{profile}')
                shutil.copytree(source, folder)
                for mod in available - expected:
                    (folder / 'mods' / files[mod]).unlink()
                if profile == 'fabric':
                    (folder / 'mods/Cardboard.jar').unlink()
                try:
                    cold_start(folder, launcher, all_mods, expected, profile, game)
                    passed += 1
                    print('GENERATION_PASS', trial, stack, profile, flush=True)
                except (AssertionError, RuntimeError, TimeoutError, subprocess.SubprocessError) as failure:
                    recorded = generation_errors(folder)
                    if terrain_control.known_control_failure(folder, game, profile, expected, failure, recorded):
                        known.append(folder.name)
                        print(f'::warning::KNOWN_TERRALITH_CONTROL {folder.name} '
                              'JFR confirmed Recursive update in StructureTemplateManager.get', flush=True)
                        continue
                    failures.append(f'{folder.name}: {failure}')
                    print('GENERATION_FAIL', failures[-1], flush=True)
    # A reproduced baseline defect is always reported separately, never counted as a pass.
    summary = f'World generation: {passed} passed, {len(known)} known control failures, {len(failures)} blocking failures'
    print(summary, flush=True)
    if os.environ.get('GITHUB_STEP_SUMMARY'):
        with Path(os.environ['GITHUB_STEP_SUMMARY']).open('a') as report:
            print('### ' + summary, file=report)
            for name in known:
                print(f'- {name} reproduced the Terralith recursive update. See worldgen-errors.log.', file=report)
    if failures:
        raise AssertionError('World generation failures: ' + '\n'.join(failures))


def terrain_ready(console, server):
    log = console.read_text(errors='replace')
    if 'TERRALITH_PROBE_FAIL' in log or server.poll() is not None:
        raise AssertionError('Terrain probe failed or exited before shutdown')
    return 'TERRALITH_PROBE_PASS ' in log


def terrain_trial(folder, launcher, expected, inspect):
    with_c2me = 'c2me' in expected
    checks = 'performance' if with_c2me else 'stock'
    if inspect:
        shutil.copyfile(client.FIXTURES / 'PatchControl.jar', folder / 'mods/PatchControl.jar')
        (folder / 'check-terralith').touch()
    initial = None
    for phase in (('initial', 'restart') if inspect else ('initial',)):
        if phase == 'restart':
            (folder / 'restore-terralith').touch()
        console = folder / f'console-{phase}.log'
        server, output = harness.start(folder, phase, shutil.which('java'), launcher)
        try:
            client.wait_for_server_command_loop(folder)
            if inspect:
                # Two sequential 45-second limits cover chunk generation and template loading.
                harness.wait_until(lambda: terrain_ready(console, server), 95, 'Terrain probe did not finish')
        finally:
            harness.stop(server, output)
        harness.verify_console_log(console, checks)
        log = console.read_text(errors='replace')
        loaded = check_hybrid_mods(log, expected | {'cardboard'}, with_c2me)
        if f"Loading Minecraft {harness.LOCK['minecraft']} with Fabric Loader " not in log:
            raise AssertionError('Incorrect terrain game version')
        if ('cardboard_patch_control' in loaded) != inspect or not (folder / 'audit-world/level.dat').is_file():
            raise AssertionError('Wrong terrain fixture or missing world')
        if inspect:
            evidence = [line.split('TERRALITH_PROBE_PASS ', 1)[1] for line in log.splitlines()
                        if 'TERRALITH_PROBE_PASS ' in line]
            if len(evidence) != 1 or 'templates=366' not in evidence[0]:
                raise AssertionError('Missing terrain probe evidence')
            if phase == 'restart' and evidence != initial:
                raise AssertionError(f'Generated terrain changed across restart: {initial} vs {evidence}')
            initial = evidence
            print('TERRALITH_VERIFIED', folder.name, phase, evidence[0], flush=True)


def terrain_stress(root):
    """Cold generation at normal worker counts with no JVM recording or modified resources."""
    launcher = client.provision(root, 'cardboard')
    all_mods = provision_hybrid(root, True)
    files = {mod['name'].split()[0].lower(): mod['file']
             for mod in harness.LOCK['hybrid'] + harness.LOCK['performance']}
    stacks = {'terrain-only': {'terralith', 'lithostitched'}, 'full': all_mods - {'c2me'}, 'c2me': all_mods}
    failures = []
    for trial, seed in enumerate((263264, 263264, 263264, 263264, 263264, -2641, 17041, 987654321), 1):
        for stack, expected in stacks.items():
            folder = root.with_name(f'{root.name}-{trial}-{stack}')
            shutil.copytree(root, folder)
            for mod in all_mods - expected:
                (folder / 'mods' / files[mod]).unlink()
            properties = folder / 'server.properties'
            lines = [line for line in properties.read_text().splitlines() if not line.startswith('level-seed=')]
            properties.write_text('\n'.join(lines + [f'level-seed={seed}', '']))
            try:
                terrain_trial(folder, launcher, expected, trial == 1)
                print('TERRALITH_PASS', trial, stack, seed, flush=True)
            except (AssertionError, RuntimeError, TimeoutError, subprocess.TimeoutExpired) as failure:
                failures.append(f'{folder.name}: {failure}')
                print('TERRALITH_FAIL', failures[-1], flush=True)
    if failures:
        raise AssertionError('Terralith stress failures: ' + '\n'.join(failures))


def walk_sessions(root, phase, console):
    """Keep the live guest load separate from the two fixed status workloads."""
    client.wait_for_server_command_loop(root)
    asyncio.run(asyncio.wait_for(client.ping(), 12))
    pairs = 3 if phase == 'initial' else 1
    for pair in range(1, pairs + 1):
        session = client.connect('cardboard', root / f'client-{phase}-{pair}.log', stack='travel', phase=phase)
        if phase == 'initial' and session.count('TRAVEL_CLIENT_PASS ') != 2:
            raise AssertionError('The client did not finish both ten-minute walks')
        log = console.read_text(errors='replace')
        harness.verify_console_log(console)
        if phase == 'initial':
            for visit in (2 * pair - 1, 2 * pair):
                marker = f'TRAVEL_PASS visit={visit} '
                lines = [line for line in log.splitlines() if marker in line]
                if len(lines) != 1:
                    raise AssertionError(f'Expected exactly one completed server walk for visit {visit}')
                print(lines[0], flush=True)
        elif log.count('TRAVEL_RESTORED markers=6 ') != 2:
            raise AssertionError('Expected saved blocks and player position on both reconnects')
        if (log.count('DirectGuest lost connection:') != 2 * pair or 'Timed out' in log
                or 'handleDisconnection() called twice' in log):
            raise AssertionError('Unexpected disconnects during travel')


def travel_control(root, launcher, args):
    # A flat, unobstructed route keeps client walking independent of terrain and hunger.
    properties = root / 'server.properties'
    lines = properties.read_text().splitlines()
    for i, line in enumerate(lines):
        if line.startswith('generator-settings='):
            settings = json.loads(line.split('=', 1)[1])
            settings['structure_overrides'] = []
            lines[i] = 'generator-settings=' + json.dumps(settings, separators=(',', ':'))
    lines.remove('generate-structures=true')
    properties.write_text('\n'.join(lines + ['generate-structures=false', 'gamemode=creative', '']))
    for phase in ('initial', 'restart'):
        console = root / ('console-' + phase + '.log')
        phase_args = args + ['-Dcardboard.testRestart=' + str(phase == 'restart').lower()]
        server, output = harness.start(root, phase, shutil.which('java'), launcher, jvm_args=phase_args)
        try:
            walk_sessions(root, phase, console)
        finally:
            harness.stop(server, output)
        harness.verify_console_log(console)
        regions = list((root / 'audit-world').rglob('region/r.*.mca'))
        if len(regions) < 16:
            raise AssertionError(f'Only {len(regions)} regions persisted along the 9,600+ block route')
        print('TRAVEL_SAVED_REGIONS', phase, len(regions), flush=True)
        print('RELEASE_STACK_PASS travel', phase, flush=True)


def run(root, profile):
    if profile == 'hybrid-control':
        return generation_controls(root)
    if profile == 'terrain-stress':
        return terrain_stress(root)
    hybrid = profile in ('hybrid', 'hybrid-c2me')
    with_c2me = profile == 'hybrid-c2me'
    checks = 'performance' if with_c2me else 'stock'
    if hybrid:
        profile = 'clover'
    legacy_graves = profile == 'clover-graves-2.2'
    check_services = profile == 'clover' and not hybrid
    if legacy_graves:
        profile = 'clover'
    launcher = client.provision(root, 'cardboard')
    if hybrid:
        expected_mods = provision_hybrid(root, with_c2me)
    (root / 'plugins').mkdir(exist_ok=True)
    shutil.copyfile(client.FIXTURES / 'CardboardReleaseProbe.jar', root / 'plugins/CardboardReleaseProbe.jar')
    args = ['-Dcardboard.testStack=' + profile]
    if profile == 'clover':
        if check_services:
            args.append('-Dcardboard.testCloverServices=true')
        for name in PLUGINS:
            fixture = 'CloverGraves-2.2' if legacy_graves and name == 'CloverGraves' else name
            install(root / 'plugins', name, fixture=fixture)
        if legacy_graves:
            args.append('-Dcardboard.legacyGraves=true')
        args.append('-Dclovergraves.compatTest=true')
    elif profile == 'worldedit':
        install(root / 'plugins', 'WorldEdit')
    elif profile == 'carpet':
        install(root / 'mods', 'carpet')
    elif profile == 'travel':
        return travel_control(root, launcher, args)
    elif profile == 'velocity':
        properties = root / 'server.properties'
        properties.write_text(properties.read_text().replace('server-port=25589', 'server-port=25591'))
        (root / 'spigot.yml').write_text('config-version: 12\nsettings:\n  bungeecord: true\n')
    else:
        raise ValueError(profile)
    for phase in ('initial', 'restart'):
        console = root / ('console-' + phase + '.log')
        phase_args = args + ['-Dcardboard.testRestart=' + str(phase == 'restart').lower()]
        server, output = harness.start(root, phase, shutil.which('java'), launcher, jvm_args=phase_args)
        try:
            time.sleep(5)
            log = console.read_text(errors='replace')
            if hybrid:
                check_hybrid_mods(log, expected_mods, with_c2me)
                print('HYBRID_MODS_ACTIVE', phase, sorted(expected_mods), flush=True)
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
            if profile == 'carpet' and 'carpet 26.4.1+v261219' not in log:
                raise AssertionError('Carpet was not loaded')
            harness.verify_console_log(console, checks)
            if profile == 'velocity':
                asyncio.run(asyncio.wait_for(client.verify_proxy_required(), 12))
            with velocity(root, phase) if profile == 'velocity' else nullcontext():
                if profile != 'velocity':
                    asyncio.run(asyncio.wait_for(client.ping(), 12))
                session = client.connect('cardboard', root / f'client-{phase}.log', stack=profile, phase=phase)
                if profile == 'clover':
                    for round_id in (1, 2):
                        if session.count(f'STACK_TAB_CLIENT_PASS round={round_id} ') != 1:
                            raise AssertionError(f'No guest entry and scoreboard team in round {round_id}')
                        if sum('[CHAT]' in line and f'ReleaseGuest{round_id}' in line for line in session.splitlines()) != 1:
                            raise AssertionError(f'Expected one chat delivery for round {round_id}')
            harness.wait_until(lambda: console.read_text(errors='replace').count('STACK_QUIT round=') == 2,
                               10, 'Missing guest disconnects')
            log = console.read_text(errors='replace')
            if sum('DirectGuest' in line and 'logged in with entity id' in line for line in log.splitlines()) != 2:
                raise AssertionError('Missing guest connections')
            if profile == 'worldedit' and log.count('STACK_WORLDEDIT_PASS ') != 2:
                raise AssertionError('Expected two cross-chunk WorldEdit reads per server session')
            if check_services and log.count('STACK_CLOVER_SERVICES_PASS ') != 2:
                raise AssertionError('Missing live TAB, PlaceholderAPI, reputation or report storage checks')
            if check_services and log.count('STACK_PERMISSIONS_PASS ') != 2:
                raise AssertionError('Missing UltraPermissions and CloverCheck results')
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
            expected = 2 if profile == 'carpet' else int(profile == 'clover' and phase == 'initial')
            if profile == 'carpet' and phase == 'restart' and log.count('STACK_DEFAULT_DROPS_PASS') != 2:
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
        harness.verify_console_log(console, checks)
        if profile == 'clover':
            stopped = console.read_text(errors='replace')
            for name in PLUGINS:
                if stopped.count(f'Disabling {name} v') != 1:
                    raise AssertionError(f'Expected one disable for {name}')
        print('RELEASE_STACK_PASS', profile, phase, flush=True)


if __name__ == '__main__':
    if len(sys.argv) == 3 and sys.argv[1] == '--fetch-tab':
        fetch_tab_fixture(Path(sys.argv[2]))
        sys.exit(0)
    name = sys.argv[1]
    work = harness.ROOT / 'build/release-stack' / name
    try:
        run(work, name)
    except Exception:
        for path in work.glob('*.log'):
            if not path.name.startswith('gc-'):
                print(path.name, '\n'.join(path.read_text(errors='replace').splitlines()[-155:]), flush=True)
        raise
