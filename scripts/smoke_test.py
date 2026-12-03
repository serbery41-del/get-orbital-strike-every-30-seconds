#!/usr/bin/env python3
"""Start a real disposable Fabric server and exercise every command via its console."""
import pathlib
import math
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
MOD = ROOT / 'build/libs/orbital-tnt-cannon-survival-1.2.0.jar'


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
                    return line
            raise TimeoutError('Test client did not receive: ' + text)

        try:
            expect('Done (', 180)
            command('orbitalcannon toggle', 'Orbital cannon paused.')
            command('orbitalcannon toggle', 'Orbital cannon enabled.')
            command('orbitalcannon interval 5', 'lock-on interval set to 5 seconds.')
            command('orbitalcannon interval 4', 'Integer must not be less than 5')
            command('orbitalcannon mode nuke', 'mode set to nuke.')
            command('orbitalcannon mode stab', 'mode set to stab.')
            command('orbitalcannon mode wither', 'mode set to wither.')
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
                    ('nuke', 'easy', 48), ('nuke', 'medium', 120), ('nuke', 'hard', 480),
                    ('wither', 'easy', 48), ('wither', 'medium', 120), ('wither', 'hard', 240)]:
                # Isolate each strike so earlier payloads cannot be re-tracked as new ones.
                process.stdin.write('kill @e[type=minecraft:tnt]\nkill @e[type=minecraft:wither_skull]\nsay TEST_CLEAR\n')
                process.stdin.flush()
                expect('TEST_CLEAR', 30)
                # Allow packets from the prior barrage to drain before the next warning.
                time.sleep(1)
                while not bot_lines.empty():
                    bot_lines.get_nowait()
                if mode == 'wither' and difficulty == 'easy':
                    # A durable target directly under the locked position verifies actual impact.
                    command('fill -12 99 -12 12 99 12 minecraft:obsidian', 'Successfully filled')
                command('tp OrbitalTest 0.5 100 0.5', 'Teleported OrbitalTest')
                process.stdin.write('gamemode survival OrbitalTest\n')
                process.stdin.flush()
                command('execute if entity @a[name=OrbitalTest,gamemode=survival] run say TEST_SURVIVAL', 'TEST_SURVIVAL')
                command('orbitalcannon mode ' + mode, 'mode set to ' + mode)
                command('orbitalcannon difficulty ' + difficulty, 'difficulty set to ' + difficulty)
                command('orbitalcannon interval 5', 'lock-on interval set to 5 seconds.')
                command('orbitalcannon toggle', 'Orbital cannon enabled.')
                bot_expect('TEST_WARNING', 30)
                # Keep the observer stationary and safe; lock-on must survive the mode change.
                process.stdin.write('gamemode spectator OrbitalTest\n')
                process.stdin.flush()
                command('execute if entity @a[name=OrbitalTest,gamemode=spectator] run say TEST_SPECTATOR', 'TEST_SPECTATOR')
                # Keep the locked strike but prevent another lock while packets arrive.
                command('orbitalcannon interval 300', 'lock-on interval set to 300 seconds.')
                if mode == 'stab' and difficulty == 'easy':
                    command('orbitalcannon difficulty hard', 'difficulty set to hard')
                if mode == 'wither' and difficulty == 'easy':
                    # The strike must stay on the locked position, not follow the player.
                    command('tp OrbitalTest 10.5 100 10.5', 'Teleported OrbitalTest')
                positions = []
                charged = 0
                deadline = time.monotonic() + 60
                while len(positions) < count or (mode == 'wither' and charged < count):
                    if time.monotonic() >= deadline:
                        raise TimeoutError(f'{difficulty} {mode}: got {len(positions)} spawns and {charged} charged metadata')
                    try:
                        line = bot_lines.get(timeout=1)
                    except queue.Empty:
                        if bot.poll() is not None:
                            raise RuntimeError('Test client exited during payload')
                        continue
                    marker = 'TEST_SKULL' if mode == 'wither' else 'TEST_TNT'
                    if line.startswith(marker + ' '):
                        positions.append(tuple(map(float, line.split()[1:4])))
                    elif mode == 'wither' and line.startswith('TEST_CHARGED '):
                        charged += 1
                command('orbitalcannon toggle', 'Orbital cannon paused.')
                # Check three-dimensional spacing at spawn, not only the total count.
                min_spacing = 1.95
                for i, first in enumerate(positions):
                    for second in positions[i + 1:]:
                        if math.dist(first, second) < min_spacing:
                            raise AssertionError(f'{difficulty} {mode}: payloads too close: {first}, {second}')
                deadline = time.monotonic() + 0.5
                while time.monotonic() < deadline:
                    try:
                        extra = bot_lines.get(timeout=max(0.01, deadline - time.monotonic()))
                    except queue.Empty:
                        break
                    if extra.startswith(marker + ' '):
                        raise AssertionError(f'{difficulty} {mode}: more than {count} payloads')
                if mode == 'wither' and difficulty == 'easy':
                    # Let the skulls collide and check the blue explosion can break obsidian.
                    time.sleep(8)
                    command('execute if block 0 99 0 minecraft:air run say TEST_OBSIDIAN_DESTROYED', 'TEST_OBSIDIAN_DESTROYED')
                print(f'Verified {difficulty} {mode}: {count} spaced payloads' +
                      (' with charged metadata' if mode == 'wither' else ''), flush=True)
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
