#!/usr/bin/env python3
"""Production-JAR 26.4.1 regression gate, including a real independent Fabric mod.

Run after building Cardboard, tools/port263-fixture and the compat/torture plugins.
The workload driver is the existing Linux STATUS/heap harness, not player bots.
"""
import argparse
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[2]
LOCK = json.loads((Path(__file__).with_name('port263-mods.lock.json')).read_text())
CONSOLE_PROBLEM = re.compile(r'\[(?:[^\]]*/)?(?:ERROR|SEVERE|FATAL)\]|Mixin apply failed|Exception')
OPTIONAL_COMPAT_WARNING_RE = re.compile(
    r'^\[\d{2}:\d{2}:\d{2}\] \[main/WARN\]: Error loading class: '
    r'(?P<target>ca/spottedleaf/starlight/common/(?:integration/v0/ChunkSystemHooks|thread/SchedulingUtil)) '
    r'\(java\.lang\.ClassNotFoundException: (?P=target)\)$')


def download(url, target, algorithm=None, digest=None):
    target = Path(target)
    if not target.exists():
        request = urllib.request.Request(url, headers={'User-Agent': 'Cardboard-compatibility-CI/1.0'})
        # A transient CDN or artifact-service failure must not abort the suite
        # on the first attempt. Never retry a checksum mismatch or a permanent HTTP error.
        for attempt in range(5):
            try:
                with urllib.request.urlopen(request, timeout=120) as response:
                    data = response.read()
                break
            except urllib.error.HTTPError as error:
                if error.code not in (408, 429, 500, 502, 503, 504) or attempt == 4:
                    raise
                reason = f'HTTP {error.code}'
                error.close()
            except (urllib.error.URLError, TimeoutError, ConnectionError,
                    http.client.IncompleteRead) as error:
                if attempt == 4:
                    raise
                reason = type(error).__name__
            delay = 2 ** (attempt + 1)
            print(f'Download {target.name}: {reason}; retry {attempt + 2}/5 in {delay}s',
                  file=sys.stderr, flush=True)
            time.sleep(delay)
        if digest and hashlib.new(algorithm, data).hexdigest() != digest:
            raise AssertionError(f'Download checksum mismatch: {target.name}')
        temporary = target.with_suffix(target.suffix + '.part')
        temporary.write_bytes(data)
        temporary.replace(target)
    if digest and hashlib.new(algorithm, target.read_bytes()).hexdigest() != digest:
        raise AssertionError(f'Checksum mismatch: {target.name}')


class Rcon:
    def __init__(self, port, password):
        self.port, self.password = port, password

    def command(self, text):
        with socket.create_connection(('127.0.0.1', self.port), timeout=40) as connection:
            def send(identifier, kind, payload):
                body = struct.pack('<ii', identifier, kind) + payload.encode() + b'\0\0'
                connection.sendall(struct.pack('<i', len(body)) + body)

            def exact(length):
                data = bytearray()
                while len(data) < length:
                    part = connection.recv(length - len(data))
                    if not part:
                        raise ConnectionError('RCON closed before the response finished')
                    data.extend(part)
                return data

            def receive():
                size, = struct.unpack('<i', exact(4))
                if not 10 <= size <= 4 * 1024 * 1024:
                    raise ValueError(f'Invalid RCON packet size: {size}')
                body = exact(size)
                identifier, _ = struct.unpack('<ii', body[:8])
                if body[-2:] != b'\0\0':
                    raise ValueError('Invalid RCON packet terminator')
                return identifier, bytes(body[8:-2])

            send(1, 3, self.password)
            if receive()[0] != 1:
                raise PermissionError('RCON authentication failed')
            send(2, 2, text)
            identifier, first = receive()
            if identifier != 2:
                raise ValueError('Unexpected RCON response')
            if text == 'stop':
                return first.decode()
            # Vanilla expects one request per socket read. Send the completion
            # sentinel only after the first response, avoiding TCP coalescing.
            send(3, 2, 'list')
            parts = [first]
            while True:
                identifier, body = receive()
                if identifier == 3:
                    return b''.join(parts).decode('utf-8')
                if identifier != 2:
                    raise ValueError('Unexpected RCON response')
                parts.append(body)


def wait_until(check, timeout, description):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        result = check()
        if result:
            return result
        time.sleep(1)
    raise TimeoutError(description)


def fabric_api_jar(cache, root=ROOT, lock=LOCK):
    """Select the actual distribution, never a sources, test or dev JAR."""
    properties = (root / 'gradle.properties').read_text()
    versions = re.findall(r'^\s*fabric_version\s*=\s*(\S+)\s*$', properties, re.MULTILINE)
    if len(versions) != 1 or not versions[0].endswith('+' + lock['minecraft']):
        raise ValueError(f'Invalid Fabric API version for {lock["minecraft"]}: {versions}')
    version = versions[0]
    folder = cache / 'modules-2/files-2.1/net.fabricmc.fabric-api/fabric-api' / version
    jars = list(folder.glob(f'*/fabric-api-{version}.jar'))
    if len(jars) != 1:
        raise FileNotFoundError(f'Expected one Fabric API binary for {version}, found {len(jars)}')
    digest = hashlib.sha256(jars[0].read_bytes()).hexdigest()
    if digest != lock['fabric_api_sha256']:
        raise AssertionError(f'Fabric API checksum mismatch for {version}: {digest}')
    print(f'FABRIC_API {version} sha256={digest}', flush=True)
    return jars[0]


def production_jar(root=ROOT):
    properties = dict(re.findall(r'^\s*(archives_base_name|mod_version)\s*=\s*(\S+)\s*$',
                                (root / 'gradle.properties').read_text(), re.MULTILINE))
    jar = root / 'build/libs' / f"{properties['archives_base_name']}-{properties['mod_version']}.jar"
    if not jar.is_file():
        raise FileNotFoundError(f'Build the canonical production Cardboard JAR first: {jar}')
    return jar


def write_server_properties(directory, password):
    flat = json.dumps({'biome': 'minecraft:plains', 'structure_overrides': ['minecraft:villages'], 'layers': [
        {'block': 'minecraft:bedrock', 'height': 1},
        {'block': 'minecraft:dirt', 'height': 2},
        {'block': 'minecraft:grass_block', 'height': 1},
    ]}, separators=(',', ':'))
    (directory / 'server.properties').write_text(
        f'online-mode=false\nserver-ip=127.0.0.1\nserver-port=25589\nenable-rcon=true\n'
        f'rcon.port=25590\nrcon.password={password}\nbroadcast-rcon-to-ops=false\n'
        f'level-name=audit-world\nlevel-seed=263264\nlevel-type=minecraft:flat\ngenerator-settings={flat}\ngenerate-structures=true\n'
        'spawn-protection=0\nview-distance=3\nsimulation-distance=3\npause-when-empty-seconds=0\nwhite-list=true\n')


def verify_console_log(path, stack='stock'):
    lines = path.read_text(encoding='utf-8', errors='replace').splitlines()
    errors, expected = [], []
    for line in lines:
        if not CONSOLE_PROBLEM.search(line):
            continue
        # The checksum-pinned C2ME JAR probes these two absent optional targets.
        # Match the complete WARN line, never an ERROR or another missing class.
        if stack == 'performance' and OPTIONAL_COMPAT_WARNING_RE.fullmatch(line):
            expected.append(line)
        else:
            errors.append(line)
    if errors:
        raise AssertionError(f'Server errors in {path.name}:\n' + '\n'.join(errors[:10]))
    if expected:
        print(f'EXPECTED_OPTIONAL_COMPAT_WARNINGS {path.name}: {len(expected)} C2ME ScalableLux/Starlight probes', flush=True)
    return expected


def prepare(directory, stack):
    jar = production_jar()
    if directory.exists():
        raise FileExistsError(f'Use a fresh disposable server directory: {directory}')
    (directory / 'mods').mkdir(parents=True)
    (directory / 'plugins').mkdir()
    cache = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches'
    mc = cache / 'fabric-loom' / LOCK['minecraft']
    metadata = json.loads((mc / 'mojang_minecraft_info.json').read_text())
    server = metadata['downloads']['server']
    download(server['url'], directory / 'server.jar', 'sha1', server['sha1'])
    launcher_url = ('https://meta.fabricmc.net/v2/versions/loader/'
                    f"{LOCK['minecraft']}/{LOCK['loader']}/{LOCK['installer']}/server/jar")
    download(launcher_url, directory / 'fabric-server-launch.jar')
    copy = lambda source, target: shutil.copy2(source, directory / target)
    copy(jar, 'mods/Cardboard.jar')
    copy(fabric_api_jar(cache), 'mods/FabricAPI.jar')
    copy(ROOT / 'tools/port263-fixture/build/libs/cardboard-port263-fixture-1.0.0.jar', 'mods/Fixture.jar')
    for source in ['tools/port263-fixture/build/libs/CardboardPort263Audit.jar',
                   'tools/torture/plugin/build/libs/cardboard-torture-plugin-1.0.0.jar',
                   'tools/compatibility/plugin/build/libs/cardboard-compat-probe-0.1.0.jar']:
        copy(ROOT / source, 'plugins/' + Path(source).name)
    if stack == 'performance':
        for mod in LOCK['performance']:
            download(mod['url'], directory / 'mods' / mod['file'], 'sha512', mod['sha512'])
    password = secrets.token_hex(24)
    write_server_properties(directory, password)
    (directory / 'eula.txt').write_text('eula=true\n')
    (directory / 'commands.yml').write_text('aliases:\n  port263boot_alias: ["version $1-"]\n')
    hashes = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in (directory / 'mods').glob('*.jar')}
    (directory / 'tested-artifacts.json').write_text(json.dumps({'stack': stack, 'sha256': hashes}, indent=2))
    return Rcon(25590, password)


def startup_threads(directory, phase, process):
    """Keep two JVM snapshots when a worker fails or startup stalls."""
    if phase == 'generation' and process.poll() is None:
        # A hung JVM may require SIGKILL before the normal dump-on-exit hook runs.
        try:
            subprocess.run(['jcmd', str(process.pid), 'JFR.dump', 'name=Generation',
                            'filename=' + str((directory / 'failure.jfr').resolve())],
                           capture_output=True, timeout=10, check=True)
        except (OSError, subprocess.SubprocessError) as error:
            print(f'Could not capture generation recording: {error}', flush=True)
    for index in (1, 2):
        if process.poll() is not None:
            break
        path = directory / f'threads-{phase}-{index}.log'
        try:
            with path.open('w') as stream:
                subprocess.run(['jcmd', str(process.pid), 'Thread.print', '-l'], stdout=stream,
                               stderr=subprocess.STDOUT, timeout=10, check=True)
        except (OSError, subprocess.SubprocessError) as error:
            print(f'Could not capture {path.name}: {error}', flush=True)
            break
        if index == 1:
            time.sleep(2)


class ChunkGenerationFailure(RuntimeError):
    """The live server logged a failed chunk step before completing startup."""


def start(directory, phase, java, launcher='fabric-server-launch.jar', *, jvm_args=()):
    output = (directory / f'console-{phase}.log').open('w', encoding='utf-8')
    process = subprocess.Popen([java, '-Xms512m', '-Xmx2G', '-XX:NativeMemoryTracking=summary',
                                f'-Xlog:gc:file=gc-{phase}.log:uptime,level,tags:filecount=0',
                                '--enable-native-access=ALL-UNNAMED', '-Dfile.encoding=UTF-8', '-Dcardboard.disposableAliasProbe=true',
                                *jvm_args, '-jar', launcher, 'nogui'], cwd=directory,
                               stdin=subprocess.PIPE, stdout=output, stderr=subprocess.STDOUT,
                               text=True, encoding='utf-8')
    def ready():
        if process.poll() is not None:
            raise RuntimeError(f'Server exited during startup: {process.returncode}')
        text = (directory / f'console-{phase}.log').read_text(encoding='utf-8', errors='replace')
        # A failed worldgen worker can leave the server waiting for spawn forever.
        if 'net.minecraft.ReportedException: Exception generating new chunk' in text:
            raise ChunkGenerationFailure(f'Chunk generation failed during {phase} in {directory.name}')
        return 'RCON running on' in text and 'Done (' in text
    try:
        wait_until(ready, 240, 'Server startup timed out')
        return process, output
    except BaseException:
        # Startup failed. 26.4 rejects console commands before readiness.
        try:
            if process.poll() is None:
                startup_threads(directory, phase, process)
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=15)
        finally:
            output.close()
            lines = (directory / f'console-{phase}.log').read_text(encoding='utf-8', errors='replace').splitlines()
            print('\n'.join(lines[-100:]), flush=True)
        raise


def stop(process, output):
    try:
        if process.poll() is None:
            process.stdin.write('stop\n')
            process.stdin.flush()
            try:
                process.wait(timeout=60)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=15)
                raise
        if process.returncode != 0:
            raise RuntimeError(f'Server exited with code {process.returncode}')
    finally:
        output.close()


def probe(directory, rcon, command):
    result = directory / 'plugins/CardboardPort263Audit/results.json'
    result.unlink(missing_ok=True)
    reply = rcon.command('port263audit ' + command)
    print(reply, flush=True)
    if 'PORT263_AUDIT running=' not in reply:
        raise AssertionError(f'API probe command {command} was not dispatched: {reply}')
    wait_until(result.exists, 120, 'API probe did not finish')
    values = json.loads(result.read_text())
    (directory / f'probe-{command}.json').write_text(json.dumps(values, indent=2))
    if not values or any(value != 'PASS' for value in values.values()):
        failures = {name: result for name, result in values.items() if result != 'PASS'}
        latest = directory / 'logs/latest.log'
        if latest.is_file():
            lines = latest.read_text(encoding='utf-8', errors='replace').splitlines()
            for index, line in enumerate(lines):
                if 'PORT263_AUDIT_FAIL ' in line:
                    print('\n'.join(lines[max(0, index - 16):index + 12]), flush=True)
        raise AssertionError(f'API {command}: {len(failures)} failures in {len(values)} checks: {failures}')
    if 'PORT263_AUDIT running=false' not in rcon.command('port263audit status'):
        raise AssertionError('Plugin command disappeared after the probe/data reload')
    print(f'API {command}: {len(values)} PASS', flush=True)


def matrix(directory, rcon):
    expected = {'run': (57, 54, 3), 'wave2c': (13, 13, 0), 'wave2d': (13, 13, 0)}
    for command, counts in expected.items():
        rcon.command('cardboardcompat ' + command)
        wait_until(lambda: 'running=false' in rcon.command('cardboardcompat status'), 400,
                   f'Compatibility {command} did not finish')
        summary = rcon.command('cardboardcompat summary')
        (directory / f'compat-{command}.txt').write_text(summary, encoding='utf-8')
        fields = {key: int(value) for key, value in re.findall(r'(total|pass|fail|skip)=(\d+)', summary.splitlines()[0])}
        total, passed, skipped = counts
        if fields != {'total': total, 'pass': passed, 'fail': 0, 'skip': skipped}:
            raise AssertionError(summary)
        print(summary.splitlines()[0], flush=True)


def acceptance(directory, rcon, process, seconds):
    for kind, flag, timeout in [('chunks', 'preparingChunks', 600), ('entity', 'preparingEntity', 120)]:
        rcon.command('cardboardtorture prepare ' + kind)
        wait_until(lambda: flag + '=true' not in rcon.command('cardboardtorture status'), timeout,
                   f'{kind} preparation timed out')
    status = rcon.command('cardboardtorture status')
    if 'entityPrepared=true' not in status:
        raise AssertionError(status)
    gc_log = directory / 'gc-initial.log'
    if 'PORT264_TIMING_STARTED' not in rcon.command('port263audit start-timing'):
        raise AssertionError('Could not start the server tick sampler')
    offset = gc_log.stat().st_size
    rcon.command(f'cardboardtorture start {seconds} stability')
    subprocess.run([sys.executable, str(ROOT / 'tools/torture/run.py'), 'smoke', '--duration', str(seconds),
                    '--host', '127.0.0.1', '--port', '25589', '--pid', str(process.pid),
                    '--log', str(directory / 'logs/latest.log'), '--report-dir', str(directory / 'acceptance')],
                   cwd=ROOT, check=True)
    if 'PORT264_TIMING_SAVED' not in rcon.command('port263audit stop-timing'):
        raise AssertionError('Could not save server tick timings')
    ticks = json.loads((directory / 'plugins/CardboardPort263Audit/ticks.json').read_text())
    if not ticks:
        raise AssertionError('No server tick samples during workload')
    pauses = re.findall(rb'\bPause [^\n]*? ([\d.]+)ms', gc_log.read_bytes()[offset:])

    def summary(samples):
        values = sorted(samples)
        size = len(values)
        return {'count': size, **{f'p{p}': round(values[(p * size - 1) // 100], 3) if size else None
                                 for p in (50, 95, 99, 100)}}

    metrics = {'mspt': summary(value / 1e6 for value in ticks), 'gc_pause_ms': summary(map(float, pauses))}
    (directory / 'timings.json').write_text(json.dumps(metrics, indent=2))
    print('PORT264_TIMINGS', json.dumps(metrics), flush=True)
    wait_until(lambda: 'running=false' in rcon.command('cardboardtorture status'), 45, 'Workload cleanup timed out')
    status = rcon.command('cardboardtorture status')
    (directory / 'workload-final.txt').write_text(status, encoding='utf-8')
    for expected in ['workload failures=0', 'entityTickets=0']:
        if expected not in status:
            raise AssertionError(status)
    if re.search(r'failures=[1-9]', status):
        raise AssertionError(status)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--stack', choices=['stock', 'performance'], default='stock')
    parser.add_argument('--directory', type=Path, required=True)
    parser.add_argument('--duration', type=int, default=300)
    args = parser.parse_args()
    if args.duration < 180:
        parser.error('The acceptance workload must run at least 180 seconds')
    directory = args.directory.resolve()
    java = shutil.which('java')
    if not java:
        raise FileNotFoundError('Java 25 is required')
    rcon = prepare(directory, args.stack)
    for phase in ['initial', 'restart']:
        process, output = start(directory, phase, java)
        try:
            verify_console_log(directory / f'console-{phase}.log', args.stack)
            cancelled = rcon.command('port263audit cancel').strip()
            if cancelled != 'PORT263_REMOTE_CANCELLED':
                raise AssertionError(f'Expected exactly one cancelled RCON dispatch, got {cancelled!r}')
            if 'PORT263_AUDIT running=false' not in rcon.command('port263audit_redirect'):
                raise AssertionError('Remote command rewrite did not reach the Bukkit sender')
            if phase == 'initial':
                probe(directory, rcon, 'run')
                verify_console_log(directory / f'console-{phase}.log', args.stack)
                rcon.command('minecraft:reload')
                wait_until(lambda: 'PORT263_AUDIT running=false' in rcon.command('port263audit status'),
                           60, 'Plugin command disappeared after native reload')
                matrix(directory, rcon)
                verify_console_log(directory / f'console-{phase}.log', args.stack)
                acceptance(directory, rcon, process, args.duration)
                probe(directory, rcon, 'persist')
            else:
                probe(directory, rcon, 'verify-persist')
                probe(directory, rcon, 'run')
        finally:
            stop(process, output)
        verify_console_log(directory / f'console-{phase}.log', args.stack)
    (directory / 'success.json').write_text(json.dumps({'passed': True, 'duration_seconds': args.duration, 'stack': args.stack}))
    print('PORT263_HARDENING_PASS', flush=True)


if __name__ == '__main__':
    main()
