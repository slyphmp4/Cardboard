#!/usr/bin/env python3
"""Read-only discovery for a port. Never feed unreviewed versions into a build."""
import argparse
import json
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, urlopen
import xml.etree.ElementTree as ET

GAME = json.loads(Path(__file__).with_name('port263-mods.lock.json').read_text())['minecraft']


def get(url):
    req = Request(url, headers={'User-Agent': 'CardboardPort/1.0 (https://github.com/slyphmp4/Cardboard)'})
    with urlopen(req, timeout=20) as response:
        return response.read()


def versions(url, prefix):
    return [v.text for v in ET.fromstring(get(url)).findall('versioning/versions/version')
            if v.text.startswith(prefix)][-12:]


def paper():
    builds = json.loads(get(f'https://fill.papermc.io/v3/projects/paper/versions/{GAME}/builds'))
    for b in builds[:5]:
        f = b['downloads']['server:default']
        print(b['id'], b['channel'], f['url'], f['checksums']['sha256'])


def mod(slug):
    params = urlencode({'game_versions': json.dumps([GAME]), 'loaders': '["fabric"]'})
    choices = json.loads(get(f'https://api.modrinth.com/v2/project/{slug}/version?{params}'))
    for v in choices[:2]:
        f = next(f for f in v['files'] if f['primary'])
        print(slug, v['version_number'], v['id'], f['url'], f['hashes']['sha512'])
    if not choices:
        print(slug, 'no matching Fabric build')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--game', default=GAME)
    GAME = parser.parse_args().game
    checks = {
        'Minecraft': lambda: print(next(v for v in json.loads(get(
            'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json'))['versions'] if v['id'] == GAME)),
        'Loader': lambda: print([v['loader']['version'] for v in json.loads(get(
            f'https://meta.fabricmc.net/v2/versions/loader/{GAME}')) if v['loader']['stable']]),
        'Loom': lambda: print(versions('https://maven.fabricmc.net/net/fabricmc/fabric-loom/maven-metadata.xml', '1.19.')),
        'Paper API': lambda: print(versions('https://repo.papermc.io/repository/maven-public/io/papermc/paper/paper-api/maven-metadata.xml', GAME + '.build.')),
        'Paper': paper,
        **{slug: lambda slug=slug: mod(slug) for slug in (
            'fabric-api', 'lithium', 'uXXizFIs', 'c2me-fabric', 'Vebnzrzj', 'terralith', 'lithostitched',
            'krypton', 'noisiumforked', 'scalablelux', 'alternate-current', 'proxy-protocol-support', 'cc-tweaked')},
    }
    for name, check in checks.items():
        print('Checking', name)
        try:
            check()
        except Exception as exc:
            print(name, 'lookup failed', exc)
