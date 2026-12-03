#!/usr/bin/env python3
"""Exercise prototype structures on a real disposable Fabric 1.21.11 server."""
import pathlib
import queue
import shutil
import subprocess
import tempfile
import threading
import time
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
INSTALLER = 'https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.1.0/fabric-installer-1.1.0.jar'
API = 'https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.141.4+1.21.11/fabric-api-0.141.4+1.21.11.jar'
MOD = ROOT / 'build/libs/null-arena-0.1.0-dev.jar'


def download(url, target):
    with urllib.request.urlopen(url, timeout=60) as source, open(target, 'wb') as dest:
        shutil.copyfileobj(source, dest)


def main():
    with tempfile.TemporaryDirectory(prefix='null-arena-test-') as directory:
        path = pathlib.Path(directory)
        download(INSTALLER, path / 'installer.jar')
        subprocess.run(['java', '-jar', 'installer.jar', 'server', '-mcversion', '1.21.11',
                        '-loader', '0.18.6', '-downloadMinecraft'], cwd=path, check=True, timeout=180)
        (path / 'eula.txt').write_text('eula=true\n')
        (path / 'server.properties').write_text('online-mode=false\nserver-port=0\nspawn-protection=0\n')
        (path / 'mods').mkdir()
        download(API, path / 'mods/fabric-api.jar')
        shutil.copy2(MOD, path / 'mods')
        server = subprocess.Popen(['java', '-Xmx1G', '-jar', 'fabric-server-launch.jar', 'nogui'],
                                  cwd=path, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                  stderr=subprocess.STDOUT, text=True, bufsize=1)
        lines = queue.Queue()
        def collect():
            for line in server.stdout:
                print(line, end='', flush=True)
                lines.put(line)
        threading.Thread(target=collect, daemon=True).start()
        def expect(text, timeout=60):
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                try:
                    line = lines.get(timeout=1)
                except queue.Empty:
                    if server.poll() is not None:
                        raise RuntimeError('Server exited waiting for ' + text)
                    continue
                if text in line:
                    return
            raise TimeoutError('Server did not output ' + text)
        def command(cmd, expected):
            print('TEST COMMAND:', cmd, flush=True)
            server.stdin.write(cmd + '\n'); server.stdin.flush()
            expect(expected)
        try:
            expect('Done (', 180)
            command('forceload add -32 -32 144 64', 'Marked')
            # Test above the terrain so that the entire structure volume is air.
            command('execute in minecraft:overworld positioned 0 200 0 run null anvil', 'Building Anvil Cannon Machine')
            expect('Anvil Cannon Machine construction complete.')
            command('execute if block 0 200 17 minecraft:iron_block run say TEST_CANNON_BASE', 'TEST_CANNON_BASE')
            command('execute in minecraft:overworld positioned 0 200 0 run null anvil', 'Build area blocked')
            command('execute in minecraft:overworld positioned 96 200 0 run null landmark spawn', 'Building Blue NULL Capital')
            expect('Blue NULL Capital construction complete.')
            command('execute if block 96 201 35 minecraft:blue_concrete run say TEST_BLUE_WALL', 'TEST_BLUE_WALL')
            command('execute if block 96 210 25 minecraft:sea_lantern run say TEST_KEEP_LIGHT', 'TEST_KEEP_LIGHT')
            command('stop', 'Stopping the server')
            server.wait(timeout=60)
            if server.returncode:
                raise RuntimeError('Server returned ' + str(server.returncode))
            print('Real-server structure tests passed.', flush=True)
        finally:
            if server.poll() is None:
                server.kill(); server.wait()


if __name__ == '__main__':
    main()
