#!/usr/bin/env python3
"""Start a real disposable Fabric server and exercise every command via its console."""
import pathlib
import queue
import shutil
import socket
import subprocess
import tempfile
import threading
import time
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
INSTALLER = 'https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.1.0/fabric-installer-1.1.0.jar'
API = 'https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.141.4+1.21.11/fabric-api-0.141.4+1.21.11.jar'
MOD = ROOT / 'build/libs/orbital-tnt-cannon-survival-1.1.0.jar'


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
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            port = sock.getsockname()[1]
        (server / 'server.properties').write_text(
            f'online-mode=false\nserver-ip=127.0.0.1\nserver-port={port}\nspawn-protection=0\nallow-flight=true\n')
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

        bot = None
        bot_lines = queue.Queue()

        def bot_expect(text, timeout=40):
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                try:
                    line = bot_lines.get(timeout=1)
                except queue.Empty:
                    if bot.poll() is not None:
                        raise RuntimeError('Test client exited before: ' + text)
                    continue
                if text in line:
                    return
            raise TimeoutError('Test client did not receive: ' + text)

        try:
            expect('Done (', 180)
            command('orbitalcannon toggle', 'Orbital cannon paused.')
            command('orbitalcannon toggle', 'Orbital cannon enabled.')
            command('orbitalcannon interval 5', 'lock-on interval set to 5 seconds.')
            command('orbitalcannon interval 4', 'Integer must not be less than 5')
            command('orbitalcannon mode nuke', 'mode set to nuke.')
            command('orbitalcannon mode stab', 'mode set to stab.')
            for difficulty in ('easy', 'medium', 'hard'):
                command('orbitalcannon difficulty ' + difficulty, 'difficulty set to ' + difficulty)
            command('orbitalcannon difficulty invalid', 'Incorrect argument')
            command('orbitalcannon difficulty medium', 'difficulty set to medium')
            command('orbitalcannon hud', 'countdown HUD disabled.')
            command('orbitalcannon hud', 'countdown HUD enabled.')
            command('orbitalcannon toggle', 'Orbital cannon paused.')
            bot = subprocess.Popen(['node', str(ROOT / 'scripts/test_client.cjs'), str(port)],
                                   stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                   stderr=subprocess.STDOUT, text=True, bufsize=1)
            def collect_bot():
                for line in bot.stdout:
                    print('CLIENT:', line, end='', flush=True)
                    bot_lines.put(line)
            threading.Thread(target=collect_bot, daemon=True).start()
            bot_expect('TEST_CLIENT_READY')
            expect('OrbitalTest joined the game')
            command('effect give OrbitalTest minecraft:resistance 9999 255 true', 'Applied effect')
            # A non-operator must not be able to resume the paused cannon.
            bot.stdin.write('permission-test\n')
            bot.stdin.flush()
            time.sleep(2)
            command('orbitalcannon toggle', 'Orbital cannon enabled.')
            command('orbitalcannon toggle', 'Orbital cannon paused.')
            for mode, difficulty, count in [
                    ('stab', 'easy', 36), ('stab', 'medium', 90), ('stab', 'hard', 360),
                    ('nuke', 'easy', 48), ('nuke', 'medium', 120), ('nuke', 'hard', 480)]:
                command('orbitalcannon mode ' + mode, 'mode set to ' + mode)
                command('orbitalcannon difficulty ' + difficulty, 'difficulty set to ' + difficulty)
                command('orbitalcannon toggle', 'Orbital cannon enabled.')
                bot_expect('TEST_WARNING', 20)
                # A difficulty change during the warning applies only to the next lock-on.
                if mode == 'stab' and difficulty == 'easy':
                    command('orbitalcannon difficulty hard', 'difficulty set to hard')
                for _ in range(count):
                    bot_expect('TEST_TNT', 20)
                command('orbitalcannon toggle', 'Orbital cannon paused.')
                # All entities in a payload spawn on the same tick. Check for extra
                # packets as well, so an accidentally larger payload cannot pass.
                deadline = time.monotonic() + 0.5
                while time.monotonic() < deadline:
                    try:
                        extra = bot_lines.get(timeout=max(0.01, deadline - time.monotonic()))
                    except queue.Empty:
                        break
                    if 'TEST_TNT' in extra:
                        raise AssertionError(f'{difficulty} {mode}: more than {count} TNT')
                print(f'Verified {difficulty} {mode} warning and {count} TNT spawn packets.', flush=True)
            bot.stdin.write('exit\n')
            bot.stdin.flush()
            bot.wait(timeout=10)
            command('stop', 'Stopping the server')
            process.wait(timeout=45)
            if process.returncode != 0:
                raise RuntimeError('Server exited with code ' + str(process.returncode))
            print('Fabric server console command smoke test passed.')
        finally:
            if bot is not None and bot.poll() is None:
                bot.kill()
                bot.wait()
            if process.poll() is None:
                process.kill()
                process.wait()


if __name__ == '__main__':
    main()
