"""Run two Minecraft clients and a dedicated LuckPerms server; require successful exits."""
import json
import os
from pathlib import Path
import subprocess
import time

root = Path(__file__).resolve().parents[2]
launches = json.loads((root / 'build/integrated-lan-launch.json').read_text())
exchange = root / 'build/integrated-lan-exchange'
if exchange.exists() or (root / 'run-integrated-smoke/integrated-smoke.success').exists():
    raise SystemExit('Use fresh disposable run directories for this smoke')
logs = [root / 'integrated-lan-host.log', root / 'integrated-lan-guest.log', root / 'integrated-lan-luckperms-server.log']
processes = []
handles = []
try:
    for index, (launch, log) in enumerate(zip(launches, logs)):
        command = launch['command']
        if index < 2 and os.environ.get('GITHUB_ACTIONS') == 'true':
            # Match Loom's execWithXvfb. GitHub-hosted runners expose a CPU Vulkan
            # device (Mesa lavapipe) which RenderPearl otherwise filters out.
            command = [command[0], '-Drenderpearl.vulkan.allowcpudevice=true', *command[1:]]
            command = ['xvfb-run', '-a', '-n', str(101 + index),
                       '-s', '-screen 0 1280x720x24 +extension GLX +render -noreset'] + command
        handle = log.open('w', encoding='utf-8')
        handles.append(handle)
        processes.append(subprocess.Popen(command, cwd=launch['cwd'], stdout=handle,
                                          stderr=subprocess.STDOUT, start_new_session=True))
    deadline = time.monotonic() + 900
    next_progress = time.monotonic() + 30
    while any(process.poll() is None for process in processes):
        if any(process.poll() not in (None, 0) for process in processes):
            raise RuntimeError(f'Client failed: {[process.poll() for process in processes]}')
        if time.monotonic() > deadline:
            raise TimeoutError('LAN smoke exceeded 15 minutes')
        if time.monotonic() > next_progress:
            for log in logs[:2]:
                content = log.read_text(errors='replace')
                if 'Failed to create backend Vulkan' in content and 'Failed to create backend OpenGL' in content:
                    raise RuntimeError(f'No rendering backend for {log.name}')
            markers = sorted(path.name for path in exchange.glob('*'))
            print(f'LAN smoke progress: markers={markers}, exits={[process.poll() for process in processes]}', flush=True)
            next_progress = time.monotonic() + 30
        time.sleep(1)
    if any(process.returncode != 0 for process in processes):
        raise RuntimeError(f'Client exit codes: {[process.returncode for process in processes]}')
    host = logs[0].read_text(errors='replace')
    guest = logs[1].read_text(errors='replace')
    for marker in ['INTEGRATED_SMOKE_PASS', 'INTEGRATED_LAN_HOST_PASS 1', 'INTEGRATED_LAN_HOST_PASS 2']:
        if marker not in host:
            raise AssertionError(f'Missing host marker: {marker}')
    if host.count('BRIGADIER_CLIENT_PASS ') != 2:
        raise AssertionError('Native Brigadier arguments did not pass in both LAN worlds')
    for marker in ['CLICK_DIALOG_CLIENT_PACKETS_PASS ', 'DIALOG_CLIENT_UI_PASS ', 'DIALOG_STOP_CLEANUP_PASS', 'CONFIGURATION_DIALOG_CLIENT_PASS ']:
        if host.count(marker) != 2:
            raise AssertionError(f'Dialog/callback scope did not pass in both LAN worlds: {marker}')
    if host.count('SERVER_ALIAS_CLIENT_PASS') != 2 or host.count('INTEGRATED_RESTART_PASS ') != 2:
        raise AssertionError('Alias/restart client scopes did not pass in both worlds')
    if (root / 'run-integrated-smoke/integrated-script-ran').exists():
        raise AssertionError('Integrated restart armed an external launcher')
    if host.count('WINTER_PVP_PASS ') != 2 or host.count('WINTER_POTION_PASS ') != 2:
        raise AssertionError('Ice Ball PvP and Freezing potion checks must pass in both LAN worlds')
    if host.count('PLAYER_STATE_PACKETS_PASS ') != 2:
        raise AssertionError('Personal player state was not verified in both LAN worlds')
    if host.count('WORLD_EFFECT_PACKETS_PASS ') != 2:
        raise AssertionError('Both LAN worlds must verify world note and particle packets')
    if 'INTEGRATED_LAN_GUEST_PASS' not in guest:
        raise AssertionError('Missing guest PASS marker')
    for world in (1, 2):
        if (host.count(f'LAN_MAP_PASS guest=false world={world} ') != 1
                or guest.count(f'LAN_MAP_PASS guest=true world={world} ') != 1):
            raise AssertionError(f'Both LAN viewers must receive independent map colors in world {world}')
    if 'CONFIGURATION_GUEST_ABORT_PASS ' not in guest or 'CONFIGURATION_CANCELLED_PASS ' not in host:
        raise AssertionError('Disconnecting during a blocking configuration did not cancel its worker')
    dedicated = logs[2].read_text(errors='replace')
    if 'LUCKPERMS_FABRIC_PASS SmokeGuest' not in dedicated or 'DEDICATED_LUCKPERMS_PASS' not in dedicated:
        raise AssertionError('Missing dedicated LuckPerms PASS markers')
    if 'CONFIGURATION_DEDICATED_PASS ' not in dedicated:
        raise AssertionError('Configuration did not return a real TCP player with LuckPerms permissions')
    if not (exchange / 'guest.success').is_file() or not (exchange / 'dedicated.success').is_file() or not (root / 'run-integrated-smoke/integrated-smoke.success').is_file():
        raise AssertionError('Missing client success files')
    print('INTEGRATED_LAN_LUCKPERMS_PASS: both clients and dedicated server exited normally', flush=True)
finally:
    for process in processes:
        if process.poll() is None:
            # Only these disposable client process groups are owned by this harness.
            os.killpg(process.pid, 15)
    for handle in handles:
        handle.close()
    for log in logs:
        if log.exists():
            for line in log.read_text(errors='replace').splitlines():
                if any(marker in line for marker in ['INTEGRATED_', 'DEDICATED_', 'LUCKPERMS_FABRIC_', 'WORLD_EFFECT_', 'PLAYER_STATE_', 'SERVER_ALIAS_', 'DIALOG_', 'CLICK_DIALOG_', 'CONFIGURATION_']):
                    print(line, flush=True)
            print(f'--- {log.name} (last 100 lines) ---', flush=True)
            print('\n'.join(log.read_text(errors='replace').splitlines()[-100:]), flush=True)

