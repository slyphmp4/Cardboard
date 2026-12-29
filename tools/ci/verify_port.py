"""Verify the resolved artifacts and the actual production archive, without updating pins."""
import hashlib
import io
import json
import os
from datetime import datetime, timezone
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile

from port263_hardening import LOCK, ROOT, fabric_api_jar, production_jar


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def metadata(jar):
    names = jar.namelist()
    require(len(names) == len(set(names)), 'Duplicate ZIP entries')
    require(names[0] == 'META-INF/MANIFEST.MF' or names[:2] == ['META-INF/', 'META-INF/MANIFEST.MF'],
            'Manifest must precede content')
    require(jar.testzip() is None, 'Invalid archive CRC')
    return json.loads(jar.read('fabric.mod.json'))


def verify(cache):
    props = dict(re.findall(r'^\s*(\w+)\s*=\s*(\S+)\s*$', (ROOT / 'gradle.properties').read_text(), re.M))
    game = props['minecraft_version']
    require(game == LOCK['minecraft'] and props['loader_version'] == LOCK['loader'], 'Fixture target mismatch')
    loom = cache / 'fabric-loom' / game
    info = json.loads((loom / 'mojang_minecraft_info.json').read_text())
    require(info['id'] == game and info['type'] == 'release', 'Wrong Minecraft distribution')
    hashes = {}
    for side in ('server', 'client'):
        data = (loom / f'minecraft-{side}.jar').read_bytes()
        require(hashlib.sha1(data).hexdigest() == info['downloads'][side]['sha1'], f'Bad {side} checksum')
        hashes[side] = digest(data)
    with ZipFile(loom / 'minecraft-extracted_server.jar') as server:
        version = json.loads(server.read('version.json'))
        for key in ('id', 'protocol_version', 'world_version', 'java_version'):
            expected = dict(id=game, protocol_version=LOCK['protocol'], world_version=LOCK['world_version'], java_version=25)
            require(version[key] == expected[key], f'Unexpected {key}: {version[key]}')
    hashes['fabric-api'] = digest(fabric_api_jar(cache).read_bytes())
    paper = props['paper_version']
    directory = cache / 'modules-2/files-2.1/io.papermc.paper/paper-api' / paper
    artifact, = directory.glob(f'*/paper-api-{paper}.jar')
    hashes['paper-api'] = digest(artifact.read_bytes())
    source = (ROOT / 'src/main/java/org/cardboardpowered/library/Libraries.java').read_text()
    require(f'"paper-api", "{paper}")' in source and f'.withSha256("{hashes["paper-api"]}")' in source,
            'Paper compile and runtime pins differ')
    with ZipFile(artifact) as api:
        api_version = json.loads(api.read('apiVersioning.json'))
        require(api_version['currentApiVersion'] == game and api_version['version'] == paper, 'Paper version mismatch')
    binary = production_jar()
    hashes['cardboard'] = digest(binary.read_bytes())
    with ZipFile(binary) as jar:
        mod = metadata(jar)
        require(mod['id'] == 'cardboard' and mod['version'] == props['mod_version'], 'Unexpanded version')
        for key, pin in {'minecraft': game, 'fabricloader': '>=' + LOCK['loader'],
                         'fabric-api': '>=' + props['fabric_version'], 'java': '>=25'}.items():
            require(mod['depends'][key] == pin, f'Invalid dependency {key}')
        jars = [row['file'] for row in mod['jars']]
        require(len(jars) == len(set(jars)), 'Duplicate nested artifact')
        for name in jars:
            hashes[name] = digest(jar.read(name))
        nested, = [name for name in jars if name.endswith(f'/iCommon-Fabric-{game}.jar')]
        with ZipFile(io.BytesIO(jar.read(nested))) as lib:
            common = metadata(lib)
            require(common['id'] == 'icommon' and common['version'] == f'0.0.0+{game}.cardboard'
                    and common['depends']['minecraft'] == game, 'iCommon target mismatch')
            adapter = 'me/isaiah/common/mixin/R1_21/MixinWorld_18.class'
            require(lib.read(adapter) == (ROOT / 'build/classes/icommonWorld' / adapter).read_bytes(),
                    'Wrong iCommon Level adapter')
    return {'commit': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip(),
            'checked_at': datetime.now(timezone.utc).isoformat(), 'minecraft': version, 'paper': api_version,
            'fabric_api': props['fabric_version'], 'loader': LOCK['loader'], 'sha256': hashes}


if __name__ == '__main__':
    report = verify(Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches')
    target = ROOT / 'build/reports/port/artifacts.json'
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps(report, indent=2) + '\n')
    print('PORT_ARTIFACTS_VERIFIED', report['commit'], report['sha256']['cardboard'])
