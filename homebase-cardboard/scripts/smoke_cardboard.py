#!/usr/bin/env python3
"""Runs the Paper jar on a real Fabric server with Cardboard and the fixes mod, then /homebase selftest.

Run from the repository root after building homebase (mvn package) and homebase-cardboard (gradle build).
"""
import json, pathlib, queue, re, shutil, subprocess, sys, threading, time, urllib.parse, urllib.request

MINECRAFT, LOADER = '1.21.11', '0.18.6'
PINNED = {'fabric-api': '0.141.4+1.21.11', 'cardboard': '1.21.11-18', 'icommon': '108'}


def get(url):
    request = urllib.request.Request(url, headers={'User-Agent': 'homebase-ci'})
    return urllib.request.urlopen(request, timeout=120).read()


def mod(mods, slug):
    query = urllib.parse.urlencode({'loaders': '["fabric"]', 'game_versions': json.dumps([MINECRAFT])})
    versions = json.loads(get(f'https://api.modrinth.com/v2/project/{slug}/version?{query}'))
    version = next(v for v in versions if v['version_number'] == PINNED[slug])
    file = next((f for f in version['files'] if f.get('primary')), version['files'][0])
    (mods / file['filename']).write_bytes(get(file['url']))


def jar(folder, pattern):
    return next(p for p in pathlib.Path(folder).glob(pattern) if not p.name.endswith('-sources.jar'))


def main():
    server = pathlib.Path('/tmp/homebase-cardboard')
    shutil.rmtree(server, ignore_errors=True)
    mods, plugins = server / 'mods', server / 'plugins'
    mods.mkdir(parents=True)
    plugins.mkdir()
    (server / 'installer.jar').write_bytes(get('https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.1.0/fabric-installer-1.1.0.jar'))
    for slug in PINNED:
        mod(mods, slug)
    plugin = jar('homebase/target', 'Homebase-*.jar')
    fixes = jar('homebase-cardboard/build/libs', 'homebase-cardboard-*.jar')
    shutil.copy(plugin, plugins / 'Homebase.jar')
    shutil.copy(fixes, mods / fixes.name)
    subprocess.run(['java', '-jar', 'installer.jar', 'server', '-mcversion', MINECRAFT, '-loader', LOADER, '-downloadMinecraft'], cwd=server, check=True)
    (server / 'eula.txt').write_text('eula=true\n')
    (server / 'server.properties').write_text('online-mode=false\nlevel-type=minecraft:flat\nview-distance=4\nsimulation-distance=4\npause-when-empty-seconds=0\n')

    process = subprocess.Popen(['java', '-Xmx3G', '-Dhomebase.audit=true', '-jar', 'fabric-server-launch.jar', 'nogui'], cwd=server,
                               stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
    lines, incoming = [], queue.Queue()

    def read():
        for line in process.stdout:
            print(line, end='', flush=True)
            lines.append(line.rstrip())
            incoming.put(line)

    threading.Thread(target=read, daemon=True).start()

    def wait(pattern, seconds):
        end = time.time() + seconds
        while time.time() < end:
            try:
                if re.search(pattern, incoming.get(timeout=1)):
                    return True
            except queue.Empty:
                if process.poll() is not None:
                    return False
        return False

    try:
        assert wait(r'Done \(', 400), 'server did not start'
        process.stdin.write('homebase selftest\n')
        process.stdin.flush()
        assert wait(r'HOMEBASE_SELFTEST_DONE', 500), 'self-test did not finish'
        process.stdin.write('stop\n')
        process.stdin.flush()
        process.wait(90)
    finally:
        if process.poll() is None:
            process.kill()

    results = [m.group(1) for line in lines if '§' not in line for m in [re.search(r'HOMEBASE_SELFTEST ((?:PASS|FAIL) .*)', line)] if m]
    passed = sum(r.startswith('PASS') for r in results)
    failed = len(results) - passed
    assert any('HOMEBASE_SHIM_AUDIT ok' in line for line in lines), 'mixin audit did not run'
    assert passed > 20 and failed == 0, f'self-test: {passed} passed, {failed} failed'
    report = {'minecraft': MINECRAFT, 'loader': LOADER, 'mods': PINNED, 'plugin': plugin.name, 'fixes': fixes.name,
              'pass': passed, 'fail': failed, 'selftest': results}
    pathlib.Path('homebase-cardboard/build/verification-cardboard.json').write_text(json.dumps(report, indent=2))


if __name__ == '__main__':
    sys.exit(main())
