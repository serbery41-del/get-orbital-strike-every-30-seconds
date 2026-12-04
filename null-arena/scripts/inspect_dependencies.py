#!/usr/bin/env python3
"""Identify actual Fabric mod IDs from official Modrinth artifacts; do not redistribute jars."""
import re
import io
import json
import urllib.request
import zipfile
import tempfile
import pathlib
import subprocess

API = 'https://api.modrinth.com/v2/project/{}/version'
PROJECTS = ('vexbot', 'orbital-plus', 'unstable-generation')
HEADERS = {'User-Agent': 'null-arena-dependency-check/0.1 (https://github.com/serbery41-del/get-orbital-strike-every-30-seconds)'}


def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers=HEADERS), timeout=60) as response:
        return response.read()


for project in PROJECTS:
    versions = json.loads(get(API.format(project)))
    compatible = [v for v in versions if '1.21.11' in v['game_versions'] and 'fabric' in v['loaders']
                  and v.get('version_type') == 'release']
    if not compatible:
        raise SystemExit('No release for Fabric 1.21.11: ' + project)
    latest = compatible[0]
    asset = next((f for f in latest['files'] if f.get('primary')), latest['files'][0])
    jar_bytes = get(asset['url'])
    with zipfile.ZipFile(io.BytesIO(jar_bytes)) as jar:
        metadata = json.loads(jar.read('fabric.mod.json'))
    if project == 'vexbot':
        with tempfile.TemporaryDirectory() as temp:
            jar_path = pathlib.Path(temp) / 'vexbot.jar'
            jar_path.write_bytes(jar_bytes)
            result = subprocess.run(['javap', '-public', '-classpath', str(jar_path), 'vexbot.api.VexBotApi'],
                                    check=True, text=True, capture_output=True)
            print('::notice title=VexBot public API::' + result.stdout.strip().replace('%', '%25').replace('\n', '%0A'))
            detail = subprocess.run(['javap', '-c', '-p', '-classpath', str(jar_path), 'vexbot.api.VexBotApi'],
                                    check=True, text=True, capture_output=True)
            for clazz in ('vexbot.bot.BotManager', 'vexbot.nick.SkinStorage', 'vexbot.nick.TeamSkinManager', 'vexbot.nick.NickManager', 'vexbot.team.TeamManager', 'vexbot.team.TeamManager$BotTeam'):
                summary = subprocess.run(['javap', '-public', '-classpath', str(jar_path), clazz],
                                         check=True, text=True, capture_output=True).stdout
                print('::notice title=VexBot manager API::' + summary[-14000:].replace('%', '%25').replace('\n', '%0A'))
            for clazz, names in [('vexbot.nick.NickManager', ('apply', 'stop')), ('vexbot.nick.TeamSkinManager', ('warm', 'onServerTick', 'applyTexture')), ('vexbot.nick.SkinStorage', ('getTexture',))]:
                listing = subprocess.run(['javap', '-c', '-p', '-classpath', str(jar_path), clazz], check=True, text=True, capture_output=True).stdout
                for method in names:
                    pos = listing.find(' ' + method + '(')
                    if pos >= 0:
                        match = re.search(r'\n  (?:public|private|protected|static) ', listing[pos + 1:])
                        end = pos + 1 + match.start() if match else len(listing)
                        text = listing[pos:end][:18000]
                        print('::notice title=' + clazz + '.' + method + ' bytecode::' + text.replace('%', '%25').replace('\n', '%0A'))
            for name in ('spawnBot', 'despawnBot', 'hunt'):
                marker = ' ' + name + '('
                pos = detail.stdout.find(marker)
                if pos < 0:
                    raise RuntimeError('API method not found: ' + name)
                end = detail.stdout.find('\n  public ', pos)
                snippet = detail.stdout[pos:end if end >= 0 else None].strip()
                print('::notice title=VexBot '+name+' bytecode::' + snippet.replace('%', '%25').replace('\n', '%0A'))
    print('::notice title=Verified dependency metadata::' + json.dumps({
        'project': project, 'version_number': latest['version_number'], 'id': metadata['id'],
        'mod_version': metadata['version'], 'depends': metadata.get('depends', {}),
        'environment': metadata.get('environment'), 'license': metadata.get('license')}, separators=(',', ':')))
