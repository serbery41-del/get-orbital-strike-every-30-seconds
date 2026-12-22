#!/usr/bin/env python3
"""Starts a real Fabric 1.21.11 server with the mod and runs its console self-test. No player joins."""
import json, pathlib, queue, re, shutil, subprocess, tempfile, threading, time, urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
INSTALLER = 'https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.1.0/fabric-installer-1.1.0.jar'
API = 'https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.141.4+1.21.11/fabric-api-0.141.4+1.21.11.jar'


def download(url, target):
    with urllib.request.urlopen(url, timeout=90) as response, open(target, 'wb') as out:
        shutil.copyfileobj(response, out)


def main():
    jar = next(p for p in (ROOT / 'build/libs').glob('homebase-fabric-*.jar') if 'sources' not in p.name)
    server = pathlib.Path(tempfile.mkdtemp(prefix='homebase-fabric-'))
    download(INSTALLER, server / 'installer.jar')
    subprocess.run(['java', '-jar', 'installer.jar', 'server', '-mcversion', '1.21.11', '-loader', '0.18.6', '-downloadMinecraft'],
                   cwd=server, check=True, timeout=300)
    (server / 'eula.txt').write_text('eula=true\n')
    (server / 'server.properties').write_text('online-mode=false\nserver-ip=127.0.0.1\nserver-port=25592\nlevel-type=minecraft:flat\n'
                                              'generate-structures=false\nview-distance=4\nsimulation-distance=4\npause-when-empty-seconds=0\n')
    (server / 'mods').mkdir(exist_ok=True)
    download(API, server / 'mods/fabric-api.jar')
    shutil.copy2(jar, server / 'mods')
    process = subprocess.Popen(['java', '-Xmx2G', '-jar', 'fabric-server-launch.jar', 'nogui'], cwd=server,
                               stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
    lines, pending = [], queue.Queue()

    def collect():
        for line in process.stdout:
            print(line, end='', flush=True)
            lines.append(line)
            pending.put(line)
    threading.Thread(target=collect, daemon=True).start()

    def expect(pattern, timeout=300):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                line = pending.get(timeout=1)
            except queue.Empty:
                if process.poll() is not None:
                    raise RuntimeError('Server exited before ' + pattern)
                continue
            match = re.search(pattern, line)
            if match:
                return match
        raise RuntimeError('Timed out waiting for ' + pattern)

    def command(text):
        process.stdin.write(text + '\n')
        process.stdin.flush()

    try:
        expect(r'Done \(')
        command('hb maps')
        expect(r'Built in: war_arena')
        command('hb selftest')
        done = expect(r'HOMEBASE_SELFTEST_DONE pass=(\d+) fail=(\d+)')
        command('stop')
        process.wait(timeout=120)
    finally:
        if process.poll() is None:
            process.kill()
    results = [l.split('HOMEBASE_SELFTEST ', 1)[1].strip() for l in lines if 'HOMEBASE_SELFTEST ' in l]
    errors = [l.strip() for l in lines if 'Scheduled task failed' in l or 'Exception ticking' in l]
    report = {'minecraft': '1.21.11', 'loader': '0.18.6', 'jar': jar.name, 'pass': int(done.group(1)), 'fail': int(done.group(2)),
              'selftest': results, 'real_player_tested': False}
    (ROOT / 'build/verification-fabric.json').write_text(json.dumps(report, indent=2) + '\n')
    assert report['fail'] == 0 and not errors, 'failures: ' + str([r for r in results if r.startswith('FAIL')] + errors[:5])
    print('HOMEBASE_FABRIC_SMOKE_PASS ' + json.dumps(report))


if __name__ == '__main__':
    main()
