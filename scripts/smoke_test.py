#!/usr/bin/env python3
"""Start a real disposable Fabric server and exercise every command via its console."""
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
MOD = ROOT / 'build/libs/orbital-tnt-cannon-survival-1.0.0.jar'


def download(url, target):
    with urllib.request.urlopen(url, timeout=60) as response, open(target, 'wb') as out:
        shutil.copyfileobj(response, out)


def main():
    if not MOD.exists():
        raise FileNotFoundError(MOD)
    with tempfile.TemporaryDirectory(prefix='orbital-server-') as directory:
        server = pathlib.Path(directory)
        download(INSTALLER, server / 'installer.jar')
        subprocess.run(['java', '-jar', 'installer.jar', 'server', '-mcversion', '1.21.11',
                        '-loader', '0.18.6', '-downloadMinecraft'], cwd=server, check=True, timeout=180)
        (server / 'eula.txt').write_text('eula=true\n')
        (server / 'server.properties').write_text('online-mode=false\nserver-port=0\nspawn-protection=0\n')
        (server / 'mods').mkdir(exist_ok=True)
        download(API, server / 'mods/fabric-api.jar')
        shutil.copy2(MOD, server / 'mods')
        process = subprocess.Popen(['java', '-Xmx1G', '-jar', 'fabric-server-launch.jar', 'nogui'],
                                   cwd=server, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                   stderr=subprocess.STDOUT, text=True, bufsize=1)
        lines = queue.Queue()

        def collect():
            for line in process.stdout:
                print(line, end='', flush=True)
                lines.put(line)
        threading.Thread(target=collect, daemon=True).start()

        def expect(text, timeout=120):
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                try:
                    line = lines.get(timeout=1)
                except queue.Empty:
                    if process.poll() is not None:
                        raise RuntimeError('Server exited before: ' + text)
                    continue
                if text in line:
                    return
            raise TimeoutError('Server did not output: ' + text)

        def command(command_line, expected):
            print('TEST COMMAND:', command_line, flush=True)
            process.stdin.write(command_line + '\n')
            process.stdin.flush()
            expect(expected, 30)

        try:
            expect('Done (', 180)
            command('orbitalcannon toggle', 'Orbital cannon paused.')
            command('orbitalcannon toggle', 'Orbital cannon enabled.')
            command('orbitalcannon interval 5', 'lock-on interval set to 5 seconds.')
            command('orbitalcannon interval 4', 'Integer must not be less than 5')
            command('orbitalcannon mode nuke', 'mode set to nuke.')
            command('orbitalcannon mode stab', 'mode set to stab.')
            command('orbitalcannon hud', 'countdown HUD disabled.')
            command('orbitalcannon hud', 'countdown HUD enabled.')
            command('stop', 'Stopping the server')
            process.wait(timeout=45)
            if process.returncode != 0:
                raise RuntimeError('Server exited with code ' + str(process.returncode))
            print('Fabric server console command smoke test passed.')
        finally:
            if process.poll() is None:
                process.kill()
                process.wait()


if __name__ == '__main__':
    main()
