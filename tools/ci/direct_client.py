"""One isolated loopback server and a separate real Minecraft client for each layer."""
import asyncio
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import uuid

import port263_hardening as harness

ROOT = harness.ROOT
sys.path.insert(0, str(ROOT / 'tools' / 'torture'))
import run as status

PORT = 25589
CLIENT = ROOT / 'tools/direct-client'
FIXTURES = ROOT / 'tools/port263-fixture/build/libs'
PROFILES = ('vanilla', 'fabric', 'cardboard', 'fixture')


async def ping():
    reader, writer = await asyncio.open_connection('127.0.0.1', PORT)
    try:
        writer.write(status.status_request('127.0.0.1', PORT, 0))
        await writer.drain()
        reply = await status.read_status_response(reader)
        version = reply['version']
        game = harness.LOCK['minecraft']
        if (version['name'] not in {game, f'Cardboard (Paper+Fabric) {game}'}
                or version['protocol'] != harness.LOCK['protocol']):
            raise AssertionError(f'Unexpected server version {version}')
        token = secrets.token_bytes(8)
        writer.write(b'\x09\x01' + token)
        await writer.drain()
        if await reader.readexactly(10) != b'\x09\x01' + token:
            raise AssertionError('Incorrect status pong')
        print('DIRECT_PING', version, flush=True)
    finally:
        writer.close()
        await writer.wait_closed()


async def reject_previous_protocol():
    # Send just a 26.4 login intention to the isolated server. The first reply
    # must be the native incompatible-version disconnect, before any login data.
    reader, writer = await asyncio.open_connection('127.0.0.1', PORT)
    try:
        host = b'127.0.0.1'
        body = (b'\x00' + status.encode_varint(778) + status.encode_varint(len(host))
                + host + PORT.to_bytes(2, 'big') + b'\x02')
        writer.write(status.encode_varint(len(body)) + body)
        await writer.drain()
        reply = await status.read_status_response(reader)
        if reply.get('translate') != 'multiplayer.disconnect.incompatible' or harness.LOCK['minecraft'] not in str(reply):
            raise AssertionError(f'Unexpected disconnect for protocol 778: {reply}')
        if await reader.read(1) != b'':
            raise AssertionError('Previous-version connection did not close')
        print('PREVIOUS_PROTOCOL_REJECTED', flush=True)
    finally:
        writer.close()
        await writer.wait_closed()


def provision(directory, profile):
    directory.mkdir(parents=True, exist_ok=False)
    client = CLIENT / ('run-' + profile)
    if client.exists() and any(client.iterdir()):
        raise FileExistsError('Refusing to reuse a client directory')
    harness.write_server_properties(directory, secrets.token_hex(24))
    # Commands and reconnects should not depend on hostile spawns on a flat map.
    with (directory / 'server.properties').open('a') as properties:
        properties.write('difficulty=peaceful\n')
    (directory / 'eula.txt').write_text('eula=true\n')
    digest = hashlib.md5(b'OfflinePlayer:DirectGuest', usedforsecurity=False).digest()
    guest = {'name': 'DirectGuest', 'uuid': str(uuid.UUID(bytes=digest, version=3))}
    (directory / 'whitelist.json').write_text(json.dumps([guest]))
    cache = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches'
    lock = harness.LOCK
    info = cache / 'fabric-loom' / lock['minecraft'] / 'mojang_minecraft_info.json'
    server = json.loads(info.read_text())['downloads']['server']
    harness.download(server['url'], directory / 'server.jar', 'sha1', server['sha1'])
    if profile == 'vanilla':
        return 'server.jar'
    url = ('https://meta.fabricmc.net/v2/versions/loader/'
           f"{lock['minecraft']}/{lock['loader']}/{lock['installer']}/server/jar")
    harness.download(url, directory / 'fabric-server-launch.jar')
    mods = directory / 'mods'
    mods.mkdir()
    shutil.copyfile(harness.fabric_api_jar(cache), mods / 'fabric-api.jar')
    if profile in ('cardboard', 'fixture'):
        jar = harness.production_jar()
        if hashlib.sha256(jar.read_bytes()).hexdigest() != os.environ['EXPECTED_SHA']:
            raise AssertionError('Canonical Cardboard checksum mismatch')
        shutil.copyfile(jar, mods / 'Cardboard.jar')
    if profile == 'fixture':
        client_mods = client / 'mods'
        client_mods.mkdir(parents=True, exist_ok=True)
        for folder in (client_mods, mods):
            shutil.copyfile(FIXTURES / 'cardboard-port263-fixture-1.0.0.jar', folder / 'fixture.jar')
        (directory / 'plugins').mkdir()
        shutil.copyfile(FIXTURES / 'CardboardPort263Audit.jar', directory / 'plugins/CardboardPort263Audit.jar')
    return 'fabric-server-launch.jar'


def connect(profile, client_log, *, stack='', phase=''):
    with client_log.open('w') as stream:
        subprocess.run(['xvfb-run', '-a', str(ROOT / 'gradlew'), '-p', str(CLIENT), 'runClient',
                        '-PconnectionProfile=' + profile, '-PreleaseStack=' + stack, '-PreleasePhase=' + phase,
                        '--no-daemon', '--max-workers=2'],
                       cwd=ROOT, timeout=360, check=True, stdout=stream, stderr=subprocess.STDOUT)
    client = client_log.read_text(errors='replace')
    if client.count('DIRECT_JOIN ' + profile + ' round=') != 2 or 'DIRECT_CLIENT_PASS ' + profile not in client:
        raise AssertionError(f'Client did not reconnect and complete both rounds on {profile}')
    for line in client.splitlines():
        if 'DIRECT_JOIN ' in line or 'DIRECT_CLIENT_PASS ' in line:
            print(line, flush=True)
    return client



def wait_for_server_command_loop(directory):
    """Synchronize with the server thread, not just its startup log messages.

    The dedicated server prints Done and starts RCON during initialization.
    A synchronous RCON command is processed by the server's main execution
    loop; its reply is a barrier before the first strict status/pong check.
    """
    properties = dict(line.split('=', 1) for line in
                      (directory / 'server.properties').read_text().splitlines()
                      if '=' in line and not line.startswith(('#', '!')))
    response = harness.Rcon(int(properties['rcon.port']),
                            properties['rcon.password']).command('minecraft:list')
    if not response.strip():
        raise AssertionError('Empty server command-loop readiness response')
    print('DIRECT_COMMAND_LOOP_READY', flush=True)


def run(profile):
    directory = ROOT / 'build/direct-client' / profile
    console = directory / 'console-join.log'
    client_log = directory / 'client.log'
    launcher = provision(directory, profile)
    # A headless bootstrap never loads the play listener. Keep this audit on
    # the production binary, with the same strict injection diagnostics.
    diagnostics = ('-Dmixin.debug.export=true', '-Dmixin.debug.countInjections=true',
                   '-Dmixin.dumpTargetOnFailure=true')
    server, output = harness.start(directory, 'join', shutil.which('java'), launcher,
                                   jvm_args=diagnostics if profile == 'cardboard' else ())
    try:
        wait_for_server_command_loop(directory)
        asyncio.run(asyncio.wait_for(ping(), 12))
        asyncio.run(asyncio.wait_for(reject_previous_protocol(), 12))
        client = connect(profile, client_log)
        log = console.read_text(errors='replace')
        if sum('DirectGuest' in line and 'logged in with entity id' in line for line in log.splitlines()) != 2:
            raise AssertionError('Server did not observe both joins')
        if profile == 'cardboard':
            for stage in ('Handshake', 'Login', 'Configuration', 'Game'):
                name = f'Server{stage}PacketListenerImpl'
                target = directory / '.mixin.out/class/net/minecraft/server/network' / (name + '.class')
                bytecode = target.read_bytes()
                if not bytecode.startswith(b'\xca\xfe\xba\xbe') or b'cardboard$' not in bytecode:
                    raise AssertionError(f'No Cardboard hooks on {name} after two logins')
                print('DIRECT_MIXIN_PASS', name, hashlib.sha256(bytecode).hexdigest(), flush=True)
        if profile == 'fixture':
            if client.count('DIRECT_PERMISSION_PASS round=') != 2 or log.count('DIRECT_ATTEMPT /cbpermprobe denied ') != 2:
                raise AssertionError('Expected two forbidden attempts and two grant/revoke cycles')
            for n in (1, 2):
                if log.count(f'DIRECT_PERMITTED DirectGuest round={n}') != 1:
                    raise AssertionError(f'Wrong permitted command count for round {n}')
                if log.count(f'DIRECT_COMMAND DirectGuest round={n}') != 1:
                    raise AssertionError(f'Missing or duplicate guest command in round {n}')
    finally:
        harness.stop(server, output)
    harness.verify_console_log(console)
    if profile == 'fixture':
        log = console.read_text(errors='replace')
        for marker in ('DIRECT_KICK_CANCELLED', 'DIRECT_KICK_ACCEPTED',
                       'DIRECT_QUIT DirectGuest round=1', 'DIRECT_QUIT DirectGuest round=2'):
            if log.count(marker) != 1:
                raise AssertionError(f'Expected exactly one {marker}, got {log.count(marker)}')
        if log.count('DirectGuest lost connection:') != 2 or 'handleDisconnection() called twice' in log:
            raise AssertionError('Expected exactly one server disconnect per guest session')
        print('DIRECT_KICK_PASS cancelled=1 accepted=1 quits=2', flush=True)
    print('DIRECT_SERVER_PASS', profile, flush=True)


if __name__ == '__main__':
    for profile in PROFILES:
        print('DIRECT_PROFILE', profile, flush=True)
        try:
            run(profile)
        except Exception:
            for log in (ROOT / 'build/direct-client' / profile).glob('*.log'):
                print(log.name, '\n'.join(log.read_text(errors='replace').splitlines()[-80:]), flush=True)
            raise
