#!/usr/bin/env python3
"""Identify actual Fabric mod IDs from official Modrinth artifacts; do not redistribute jars."""
import io
import json
import urllib.request
import zipfile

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
    with zipfile.ZipFile(io.BytesIO(get(asset['url']))) as jar:
        metadata = json.loads(jar.read('fabric.mod.json'))
    print('::notice title=Verified dependency metadata::' + json.dumps({
        'project': project, 'version_number': latest['version_number'], 'id': metadata['id'],
        'mod_version': metadata['version'], 'depends': metadata.get('depends', {}),
        'environment': metadata.get('environment'), 'license': metadata.get('license')}, separators=(',', ':')))
