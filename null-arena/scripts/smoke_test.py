#!/usr/bin/env python3
"""Exercise prototype structures on a real disposable Fabric 1.21.11 server."""
import pathlib
import re
import os
import json
import hashlib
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
VERSION = re.search(r'^mod_version=(.+)$', (ROOT / 'gradle.properties').read_text(), re.M).group(1)
MOD = ROOT / f'build/libs/null-arena-{VERSION}.jar'


def download(url, target):
    with urllib.request.urlopen(url, timeout=60) as source, open(target, 'wb') as dest:
        shutil.copyfileobj(source, dest)


def main():
    with tempfile.TemporaryDirectory(prefix='null-arena-test-') as directory:
        path = pathlib.Path(directory)
        download(INSTALLER, path / 'installer.jar')
        subprocess.run(['java', '-jar', 'installer.jar', 'server', '-mcversion', '1.21.11',
                        '-loader', '0.19.5', '-downloadMinecraft'], cwd=path, check=True, timeout=180)
        (path / 'eula.txt').write_text('eula=true\n')
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            port = sock.getsockname()[1]
        (path / 'server.properties').write_text(f'online-mode=false\nserver-ip=127.0.0.1\nserver-port={port}\nspawn-protection=0\nallow-flight=true\npvp=true\npause-when-empty-seconds=-1\n')
        (path / 'mods').mkdir()
        download(API, path / 'mods/fabric-api.jar')
        shutil.copy2(MOD, path / 'mods')
        # Required mods must produce a clear loader rejection if absent.
        missing = subprocess.run(['java', '-Xmx1G', '-jar', 'fabric-server-launch.jar', 'nogui'],
                                 cwd=path, capture_output=True, text=True, timeout=90)
        missing_text = (missing.stdout + missing.stderr).lower()
        if missing.returncode == 0 or any(name not in missing_text for name in ('vexbot', 'orbital', 'unstable')):
            raise RuntimeError('Expected missing dependency errors; got: ' + missing_text[-2500:])
        print('Verified required dependency rejection.', flush=True)
        for project, version in [('vexbot', '3.2.0+mc1.21.11'),
                                 ('orbital-plus', '1.4.0+1.21.11'),
                                 ('unstable-generation', '1.0.7')]:
            request = urllib.request.Request(f'https://api.modrinth.com/v2/project/{project}/version',
                headers={'User-Agent': 'null-arena-test/0.1 (https://github.com/serbery41-del/get-orbital-strike-every-30-seconds)'})
            with urllib.request.urlopen(request, timeout=60) as response:
                versions = json.load(response)
            candidates = [v for v in versions if v['version_number'] == version and '1.21.11' in v['game_versions']
                          and 'fabric' in v['loaders']]
            if not candidates:
                raise RuntimeError('Required Fabric version unavailable: ' + project + ' ' + version)
            files = candidates[0]['files']
            file = next((f for f in files if f.get('primary')), files[0])
            target = path / 'mods' / (project + '.jar')
            download(file['url'], target)
            actual = hashlib.sha512(target.read_bytes()).hexdigest()
            if actual != file['hashes']['sha512']:
                raise RuntimeError('Artifact checksum mismatch: ' + project)
            print('Using official', project, version, flush=True)
        server = subprocess.Popen(['java', '-Dnullarena.testmode=true', '-Xmx2G', '-jar', 'fabric-server-launch.jar', 'nogui'],
                                  cwd=path, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                  stderr=subprocess.STDOUT, text=True, bufsize=1)
        lines = queue.Queue()
        skin_events = []
        def collect():
            for line in server.stdout:
                if 'NULL guard skin' in line or 'black NULL guard skin' in line:
                    skin_events.append(line.strip())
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
                if "Probe spawn rejected by VexBot" in line:
                    raise RuntimeError("VexBot probe spawn rejected; see server exception above")
            raise TimeoutError('Server did not output ' + text)
        def expect_match(pattern, timeout=60):
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                try:
                    line = lines.get(timeout=1)
                except queue.Empty:
                    if server.poll() is not None:
                        raise RuntimeError('Server exited waiting for ' + pattern)
                    continue
                match = re.search(pattern, line)
                if match:
                    return match
            raise TimeoutError('Server did not match ' + pattern)
        def command(cmd, expected):
            print('TEST COMMAND:', cmd, flush=True)
            server.stdin.write(cmd + '\n'); server.stdin.flush()
            expect(expected)
        bot = None
        helper = None
        client_lines = queue.Queue()
        def client_expect(text, timeout=30):
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                try:
                    line = client_lines.get(timeout=1)
                except queue.Empty:
                    if bot.poll() is not None:
                        raise RuntimeError('Vanilla client exited waiting for ' + text)
                    continue
                if text in line:
                    return
                if "Probe spawn rejected by VexBot" in line:
                    raise RuntimeError("VexBot probe spawn rejected; see server exception above")
            raise TimeoutError('Vanilla client did not receive ' + text)
        try:
            expect('Done (', 180)
            command('null help', 'NULL commands:')
            command('null status', 'Null guards: desired 20/150')
            command('null botcheck NobodyPresent', 'VexBot identity NobodyPresent: false')
            command('null count 500', 'applied 150')
            command('null count 999999999999999999999999999999', 'applied 150')
            command('null count -5', 'applied 1')
            command('null count nope', 'Count not saved')
            command('null guards enabled false', 'Null guards disabled')
            persisted = json.loads((path / 'config/null_arena.json').read_text())
            assert persisted['guardCount'] == 1 and persisted['guardsEnabled'] is False, persisted
            (path / 'config/null_arena.json').write_text('{"schemaVersion":1,"guardCount":9999,"guardsEnabled":true}')
            command('null reload', 'guard count 150')
            (path / 'config/null_arena.json').write_text('{"schemaVersion":1,"guardCount":1.5,"guardsEnabled":true}')
            command('null reload', 'Reload failed; settings unchanged')
            command('null status', 'Null guards: desired 150/150')
            command('null guards count 20', 'applied 20')
            command('forceload add -32 -32 144 64', 'Marked')
            # Test above the terrain so that the entire structure volume is air.
            command('execute in minecraft:overworld positioned 0 200 0 run null anvil', 'Building Anvil Cannon Machine')
            expect('Anvil Cannon Machine construction complete.')
            command('execute if block 0 200 17 minecraft:iron_block run say TEST_CANNON_BASE', 'TEST_CANNON_BASE')
            command('execute in minecraft:overworld positioned 0 200 0 run null anvil', 'Build area blocked')
            # First cell of the 348x226x348 template is air. Put an obstruction there
            # and verify that the destructive job removes it; stop before the full city.
            command('forceload add -176 416 -176 416', 'Marked')
            command('setblock -176 64 416 minecraft:diamond_block', 'Changed the block')
            command('execute in minecraft:overworld positioned 0 64 400 run null landmark spawn', 'DESTRUCTIVE: building Blue NULL Capital')
            time.sleep(3)
            command('execute if block -176 64 416 minecraft:air run say TEST_CAPITAL_CLEARED', 'TEST_CAPITAL_CLEARED')
            command('null landmark cancel', 'Capital build cancelled')
            if os.environ.get('NULL_FULL_CAPITAL_TEST', '').lower() == 'true':
                command('execute in minecraft:overworld positioned 0 64 400 run null landmark spawn', 'DESTRUCTIVE: building Blue NULL Capital')
                expect('Blue NULL Capital construction complete;', 1200)
                command('forceload add -26 583 -26 583', 'Marked')
                command('execute if block -26 260 583 minecraft:prismarine_bricks run say TEST_CAPITAL_SPIRE', 'TEST_CAPITAL_SPIRE')
                command('execute if block -26 160 583 minecraft:dark_prismarine run say TEST_CAPITAL_BODY', 'TEST_CAPITAL_BODY')

            bot = subprocess.Popen(['node', str(ROOT / 'scripts/vanilla_client.cjs'), str(port)],
                                   stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                   text=True, bufsize=1)
            def collect_client():
                for line in bot.stdout:
                    print('CLIENT:', line, end='', flush=True)
                    client_lines.put(line)
            threading.Thread(target=collect_client, daemon=True).start()
            client_expect('VANILLA_CLIENT_READY', 60)
            # Observe both announcements from another vanilla client. A chat
            # barrier proves the observer processed messages after the join;
            # checking the console alone would not test what players see.
            while not client_lines.empty():
                client_lines.get_nowait()
            probe = subprocess.Popen(['node', str(ROOT / 'scripts/vanilla_client.cjs'), str(port), 'NullJoinProbe'],
                                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                     text=True, bufsize=1)
            probe_lines = queue.Queue()
            def collect_probe():
                for line in probe.stdout:
                    print('JOIN PROBE:', line, end='', flush=True)
                    probe_lines.put(line)
            threading.Thread(target=collect_probe, daemon=True).start()
            try:
                deadline = time.monotonic() + 60
                while time.monotonic() < deadline:
                    try:
                        if 'VANILLA_CLIENT_READY' in probe_lines.get(timeout=1):
                            break
                    except queue.Empty:
                        if probe.poll() is not None:
                            raise RuntimeError('Join probe exited before connecting')
                else:
                    raise TimeoutError('Join probe did not connect')
                # Wait for the initial position packet, sent after login has
                # progressed to an active player, before sending the barrier.
                deadline = time.monotonic() + 30
                while time.monotonic() < deadline:
                    try:
                        if 'VANILLA_TELEPORT_CONFIRMED' in probe_lines.get(timeout=1):
                            break
                    except queue.Empty:
                        if probe.poll() is not None:
                            raise RuntimeError('Join probe exited before spawn')
                else:
                    raise TimeoutError('Join probe did not receive its position')
                command('execute if entity @a[name=NullJoinProbe] run say NULL_JOIN_BARRIER', '[Server] NULL_JOIN_BARRIER')
                deadline = time.monotonic() + 30
                while time.monotonic() < deadline:
                    line = client_lines.get(timeout=max(0.01, deadline - time.monotonic()))
                    if 'VANILLA_SYSTEM_CHAT' in line and 'multiplayer.player.joined' in line:
                        raise AssertionError('Join announcement reached the observer: ' + line)
                    if ('VANILLA_SYSTEM_CHAT' in line or 'VANILLA_PROFILELESS_CHAT' in line) and 'NULL_JOIN_BARRIER' in line:
                        break
                else:
                    raise TimeoutError('Observer did not receive the join barrier')
                probe.stdin.write('exit\n'); probe.stdin.flush()
                deadline = time.monotonic() + 30
                while time.monotonic() < deadline:
                    line = client_lines.get(timeout=max(0.01, deadline - time.monotonic()))
                    if 'VANILLA_SYSTEM_CHAT' in line and 'multiplayer.player.left' in line and 'NullJoinProbe' in line:
                        break
                else:
                    raise TimeoutError('Observer did not receive the vanilla leave announcement')
                probe.wait(timeout=15)
                print('Verified silent vanilla join and normal leave announcement.', flush=True)
            finally:
                if probe.poll() is None:
                    probe.terminate()
                    try: probe.wait(timeout=10)
                    except subprocess.TimeoutExpired:
                        probe.kill(); probe.wait(timeout=10)
            # Verify public spawn/identity/despawn methods against the real pinned VexBot.
            command('gamemode spectator NullTester', 'Set NullTester')
            command('fill -10 99 -10 10 99 10 minecraft:obsidian', 'Successfully filled')
            command('execute in minecraft:overworld positioned 0.5 100 8.5 run nullguardprobe spawn NUTestBot', 'Probe spawn accepted NUTestBot')
            expect("[VexBot] 'NUTestBot' spawned at", 30)
            command('nullguardprobe claim NUTestBot', 'Probe verified VexBot NUTestBot')
            command('null botcheck NUTestBot', 'VexBot identity NUTestBot: true')
            command('nullguardprobe despawn NullTester', 'Probe refused to remove an unverified bot')
            command('nullguardprobe despawn NUTestBot', 'Probe removed verified VexBot NUTestBot')
            command('null botcheck NUTestBot', 'VexBot identity NUTestBot: false')
            command('gamemode survival NullTester', 'Set NullTester')
            command('fill -20 99 -20 60 99 20 minecraft:obsidian', 'Successfully filled')
            # The random world can generate terrain at y=100; clear the test arena
            # so the client and VexBots do not suffocate or fail spawn checks.
            print('TEST COMMAND: clear test arena', flush=True)
            server.stdin.write('fill -20 100 -20 60 105 20 minecraft:air\n'); server.stdin.flush()
            expect_match(r'Successfully filled|No blocks were filled')
            while not client_lines.empty():
                client_lines.get_nowait()
            command('tp NullTester 0.5 100 0.5 0 90', 'Teleported NullTester')
            client_expect('VANILLA_TELEPORT_CONFIRMED 0.5 100 0.5')
            # Two independent holders, real asynchronous bot joins, single-use totem stamp, and marked-totem pop.
            command('null count 1', 'applied 1')
            command('null guards enabled true', 'Null guards enabled')
            command('item replace entity NullTester weapon.offhand with minecraft:totem_of_undying[minecraft:custom_data={null_arena_totem:true}]', 'Replaced')
            one_eid = int(expect_match(r'logged in with entity id (\d+)', 60).group(1))
            one = expect_match(r'Guard ([A-Za-z0-9_]{1,16}) ready for NullTester', 60).group(1)
            assert one == '_________', one
            command('data get entity NullTester equipment.offhand', 'null_arena_totem_used: 1b')
            command('null botcheck ' + one, 'VexBot identity ' + one + ': true')
            # Verify guards do not randomly teleport to the owner when far away; they walk back at 1x speed.
            command('tp ' + one + ' 45.5 100 0.5', 'Teleported ' + one)
            time.sleep(2.0)
            print('TEST COMMAND: data get entity ' + one + ' Pos', flush=True)
            server.stdin.write('data get entity ' + one + ' Pos\n'); server.stdin.flush()
            pos_match = expect_match(r'has the following entity data: \[([-\d.]+)d,\s*([-\d.]+)d,\s*([-\d.]+)d\]')
            guard_x = float(pos_match.group(1))
            assert 18.5 < guard_x < 44.0, ('Expected guard walking back without teleporting, got x=', guard_x)
            # Verify Commander guard walks beside the owner (right flank, then custom left flank).
            while not client_lines.empty():
                client_lines.get_nowait()
            command('tp NullTester 0.5 100 0.5 0 0', 'Teleported NullTester')
            client_expect('VANILLA_TELEPORT_CONFIRMED 0.5 100 0.5')
            command('tp ' + one + ' 0.5 100 4.5', 'Teleported ' + one)
            time.sleep(2.5)
            server.stdin.write('data get entity ' + one + ' Pos\n'); server.stdin.flush()
            right_pos = expect_match(r'has the following entity data: \[([-\d.]+)d,\s*([-\d.]+)d,\s*([-\d.]+)d\]')
            rx, rz = float(right_pos.group(1)), float(right_pos.group(3))
            assert rx < 0.1 and ((rx - 0.5) ** 2 + (rz - 0.5) ** 2) ** 0.5 < 3.6, ('Right flank:', rx, rz)
            command('execute as NullTester run null custom commander left', 'NULL commander escort side set to left')
            time.sleep(2.5)
            server.stdin.write('data get entity ' + one + ' Pos\n'); server.stdin.flush()
            left_pos = expect_match(r'has the following entity data: \[([-\d.]+)d,\s*([-\d.]+)d,\s*([-\d.]+)d\]')
            lx, lz = float(left_pos.group(1)), float(left_pos.group(3))
            assert lx > 0.9 and ((lx - 0.5) ** 2 + (lz - 0.5) ** 2) ** 0.5 < 3.6, ('Left flank:', lx, lz)
            command('execute as NullTester run null custom commander right', 'NULL commander escort side set to right')
            while not client_lines.empty():
                client_lines.get_nowait()
            command('tp NullTester 0.5 100 0.5 0 90', 'Teleported NullTester')
            client_expect('VANILLA_TELEPORT_CONFIRMED 0.5 100 0.5')
            # Verify custom weapon and trim hot-swapping on active guards.
            command('execute as NullTester run null custom weapon mace', 'NULL custom weapon set to mace (1 active')
            command('data get entity ' + one + ' SelectedItem', 'minecraft:mace')
            command('execute as NullTester run null custom weapon sword', 'NULL custom weapon set to sword (1 active')
            command('data get entity ' + one + ' SelectedItem', 'minecraft:netherite_sword')
            command('execute as NullTester run null custom trim amethyst', 'NULL custom trim set to amethyst (1 active')
            command('data get entity ' + one + ' equipment.chest', 'minecraft:amethyst')
            command('execute as NullTester run null custom trim default', 'NULL custom trim set to default (1 active')
            # A stored totem keeps this same VexBot alive; hands are not required.
            command('item replace entity NullTester inventory.9 from entity NullTester weapon.offhand', 'Replaced')
            command('item replace entity NullTester weapon.offhand with minecraft:air', 'Replaced')
            time.sleep(2)
            command('null botcheck ' + one, 'VexBot identity ' + one + ': true')
            # Putting away the last totem no longer retires an existing squad.
            command('item replace entity NullTester inventory.9 with minecraft:air', 'Replaced')
            time.sleep(2)
            command('null botcheck ' + one, 'VexBot identity ' + one + ': true')
            command('execute as NullTester run null guards status', 'Your NULL squad: 1 active/pending, 0 lost')
            command('item replace entity NullTester weapon.offhand with minecraft:totem_of_undying[minecraft:custom_data={null_arena_totem:true}]', 'Replaced')
            command('data get entity ' + one, 'minecraft:netherite_chestplate')
            command('data get entity ' + one, 'minecraft:shield')
            helper = subprocess.Popen(['node', str(ROOT / 'scripts/vanilla_client.cjs'), str(port), 'NullHelper'],
                                      stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                      text=True, bufsize=1)
            helper_lines = queue.Queue()
            def collect_helper():
                for line in helper.stdout:
                    print('HELPER:', line, end='', flush=True)
                    helper_lines.put(line)
            threading.Thread(target=collect_helper, daemon=True).start()
            deadline = time.monotonic() + 60
            while time.monotonic() < deadline:
                try:
                    if 'VANILLA_CLIENT_READY' in helper_lines.get(timeout=1): break
                except queue.Empty:
                    if helper.poll() is not None: raise RuntimeError('Second vanilla client exited')
            else: raise TimeoutError('Second vanilla client did not connect')
            command('effect give NullHelper minecraft:resistance 300 3 true', 'Applied effect')
            command('effect give NullHelper minecraft:regeneration 300 3 true', 'Applied effect')
            command('tp NullHelper 24.5 100 0.5 0 90', 'Teleported NullHelper')
            command('execute as NullTester run null guards ceasefire', 'NULL squad stopped its current attack')
            command('item replace entity NullHelper weapon.offhand with minecraft:totem_of_undying[minecraft:custom_data={null_arena_totem:true}]', 'Replaced')
            two = expect_match(r'Guard ([A-Za-z0-9_]{1,16}) ready for NullHelper', 60).group(1)
            assert one != two
            command('null botcheck ' + two, 'VexBot identity ' + two + ': true')
            command('execute as NullTester run null guards roster', 'Your NULL roster 1/1: ' + one)
            command('execute as NullHelper run null guards roster', 'Your NULL roster 1/1: ' + two)
            command('execute as NullTester run null guards roster 2', 'NULL roster page out of range')
            command('execute as NullTester run null guards formation', 'NULL squad formation: default')
            command('execute as NullTester run null guards formation none', 'NULL squad formation: none')
            command('nullguardprobe formation ' + one, 'VexBot formation ' + one + ': NONE')
            command('execute as NullTester run null guards formation line', 'NULL squad formation: line')
            command('nullguardprobe formation ' + one, 'VexBot formation ' + one + ': LINE')
            command('execute as NullTester run null guards formation wedge', 'NULL squad formation: wedge')
            command('execute as NullTester run null guards formation shieldwall', 'NULL squad formation: shieldwall')
            command('execute as NullTester run null guards formation spacing tight', 'NULL formation spacing set to tight')
            command('execute as NullTester run null guards formation spacing normal', 'NULL formation spacing set to normal')
            command('execute as NullHelper run null guards formation circle', 'NULL squad formation: circle')
            command('nullguardprobe formation ' + two, 'VexBot formation ' + two + ': CIRCLE')
            command('execute as NullTester run null guards formation column', 'NULL squad formation: column')
            command('nullguardprobe formation ' + one, 'VexBot formation ' + one + ': COLUMN')
            # All profiles are retained but no player is listed in the vanilla Tab overlay.
            command('say NULL_TAB_BARRIER', '[Server] NULL_TAB_BARRIER')
            client_expect('NULL_TAB_BARRIER')
            bot.stdin.write('tab-check\n'); bot.stdin.flush()
            tab = None
            deadline = time.monotonic() + 30
            while time.monotonic() < deadline:
                line = client_lines.get(timeout=max(0.01, deadline - time.monotonic()))
                match = re.search(r'VANILLA_TAB_CHECK (\d+) (\d+)', line)
                if match: tab = tuple(map(int, match.groups())); break
            assert tab and tab[0] >= 2 and tab[1] == 0, tab
            # The helper's squad is deployed by its own descending pearl; the owner is not teleported.
            server.stdin.write('fill 14 128 -10 35 135 10 minecraft:air\n'); server.stdin.flush()
            expect_match(r'Successfully filled|No blocks were filled')
            command('tp ' + two + ' 13.5 100 0.5', 'Teleported ' + two)
            command('tp NullHelper 24.5 100 0.5 0 90', 'Teleported NullHelper')
            command('execute as NullHelper run null pearl fire', 'NULL pearl strike queued for NullHelper')
            expect('NULL pearl launched for guard ' + two, 15)
            expect('NULL pearl landed for guard ' + two, 15)
            time.sleep(1)
            command('execute if entity @a[name=' + two + ',x=24,y=100,z=0,distance=..6] run say TEST_NULL_PEARL_DEPLOYED', 'TEST_NULL_PEARL_DEPLOYED')
            command('execute if entity @a[name=NullHelper,x=24,y=100,z=0,distance=..2] run say TEST_OWNER_NOT_TELEPORTED', 'TEST_OWNER_NOT_TELEPORTED')
            command('execute as NullTester run null pearl cancel', 'Cancelled 0 queued and 0 flying NULL pearls')
            command('execute as NullHelper run null pearl fire', 'Pearl launch failed; see player message')
            command('execute if entity @a[name=' + one + ',team=null] if entity @a[name=' + two + ',team=null] run say TEST_NULL_TEAM', '[Server] TEST_NULL_TEAM')
            # Wait out spawn invulnerability so it cannot masquerade as friendly-fire protection.
            time.sleep(5)
            command('damage ' + one + ' 1 minecraft:player_attack by ' + two, 'Target is invulnerable')
            # 10-block proximity auto-attack spares scoreboard teammates and custom allies, then attacks hostiles.
            command('execute as NullHelper run null guards stance passive', 'NULL squad stance set to passive')
            command('team add friends', 'Created team')
            command('team join friends NullTester', 'Added')
            command('team join friends NullHelper', 'Added')
            command('tp NullHelper 6.5 100 0.5 0 90', 'Teleported NullHelper')
            time.sleep(1.5)
            command('nullguardprobe target ' + one, 'VexBot target ' + one + ': none')
            command('team remove friends', 'Removed team')
            command('execute as NullTester run null guards ally add NullHelper', 'Added NullHelper')
            time.sleep(1.5)
            command('nullguardprobe target ' + one, 'VexBot target ' + one + ': none')
            command('execute as NullTester run null guards ally remove NullHelper', 'Removed NullHelper')
            expect('Guard squad for ', 10)
            command('nullguardprobe target ' + one, 'VexBot target ' + one + ': NullHelper')
            command('tp NullHelper 24.5 100 0.5 0 90', 'Teleported NullHelper')
            command('execute as NullTester run null guards ceasefire', 'NULL squad stopped its current attack')
            command('nullguardprobe target ' + one, 'VexBot target ' + one + ': none')
            # A guard reports an attack on itself to its squad, then gives up
            # pursuit when the attacker moves far from both owner and guard.
            command('damage ' + one + ' 1 minecraft:player_attack by NullHelper', 'Guard squad for ')
            command('nullguardprobe target ' + one, 'VexBot target ' + one + ': NullHelper')
            command('tp NullHelper 100.5 100 0.5', 'Teleported NullHelper')
            time.sleep(1)
            command('nullguardprobe target ' + one, 'VexBot target ' + one + ': none')
            command('nullguardprobe formation ' + one, 'VexBot formation ' + one + ': COLUMN')
            command('tp NullHelper 24.5 100 0.5 0 90', 'Teleported NullHelper')
            # Owner damage requests both real splash potions, not direct effects.
            command('damage NullTester 17 minecraft:generic', 'Applied 17.0 damage to NullTester')
            expect('threw turtle master for NullTester', 30)
            expect('threw healing for NullTester', 30)
            # Allow the newly joined client to finish vanilla spawn protection.
            time.sleep(4)
            command('data get entity NullTester active_effects', 'minecraft:resistance')
            print('TEST COMMAND: data get entity NullTester Health', flush=True)
            server.stdin.write('data get entity NullTester Health\n'); server.stdin.flush()
            health = float(expect_match(r'NullTester has the following entity data: ([0-9.]+)f').group(1))
            if health <= 3: raise RuntimeError('Healing splash did not heal the holder: ' + str(health))
            # Damage by the owner orders their squad to retaliate/assist.
            command('damage NullHelper 2 minecraft:player_attack by NullTester', 'Guard squad for ')
            command('nullguardprobe target ' + one, 'VexBot target ' + one + ': NullHelper')
            command('execute as NullTester run null guards ceasefire', 'NULL squad stopped its current attack')
            command('nullguardprobe target ' + one, 'VexBot target ' + one + ': none')
            command('nullguardprobe formation ' + one, 'VexBot formation ' + one + ': COLUMN')
            # A spare must not immediately rearm a popped squad.
            command('item replace entity NullTester inventory.9 from entity NullTester weapon.offhand', 'Replaced')
            # A lethal hit pops only the first owner's marked totem and plays the Wither death sound.
            time.sleep(2)
            command('damage NullTester 100 minecraft:generic', 'Totem popped for NullTester (wither death sound)')
            expect('Guard ' + one + ' removed for ', 30)
            # Protect the observer from the other squad before waiting on packets.
            command('gamemode creative NullTester', 'Set NullTester')
            command('say NULL_VOID_BARRIER', '[Server] NULL_VOID_BARRIER')
            departure = []
            deadline = time.monotonic() + 30
            while time.monotonic() < deadline:
                try: line = client_lines.get(timeout=max(0.01, deadline - time.monotonic()))
                except queue.Empty: raise TimeoutError('Observer did not receive void barrier')
                if one in line and 'death.attack.outOfWorld' in line: departure.append('void')
                if one in line and 'multiplayer.player.left' in line: departure.append('left')
                if 'NULL_VOID_BARRIER' in line: break
            else: raise TimeoutError('Observer did not receive void barrier')
            assert departure == ['void', 'left'], departure
            command('null botcheck ' + one, 'VexBot identity ' + one + ': false')
            command('null botcheck ' + two, 'VexBot identity ' + two + ': true')
            time.sleep(2)
            command('null status', 'active/pending 1 (global maximum 300)')
            command('item replace entity NullTester inventory.9 with minecraft:air', 'Replaced')
            time.sleep(1)
            command('item replace entity NullTester inventory.9 with minecraft:totem_of_undying[minecraft:custom_data={null_arena_totem:true}]', 'Replaced')
            replacement_eid = int(expect_match(r'logged in with entity id (\d+)', 60).group(1))
            replacement = expect_match(r'Guard ([A-Za-z0-9_]{1,16}) ready for NullTester', 60).group(1)
            assert replacement_eid != one_eid, (replacement_eid, one_eid)
            command('kill ' + replacement, 'Guard ' + replacement + ' died; it will not be replaced')
            expect('Removed dead guard ' + replacement, 30)
            expect('NULL squad for NullTester wiped out; fresh totem required', 15)
            # Single-use totem verification: the spent totem still in inventory.9 cannot summon a new squad.
            command('data get entity NullTester Inventory', 'null_arena_totem_used: 1b')
            time.sleep(3)
            command('execute as NullTester run null guards status', 'No active NULL squad')
            command('null botcheck ' + replacement, 'VexBot identity ' + replacement + ': false')
            command('null status', 'active/pending 1 (global maximum 300)')
            # /null totem reset recharges spent totems; /null guards dismiss retires the re-summoned squad cleanly.
            command('execute as NullTester run null totem reset', 'Recharged 1 Totem(s) of Null')
            recharged_guard = expect_match(r'Guard ([A-Za-z0-9_]{1,16}) ready for NullTester', 60).group(1)
            command('execute as NullTester run null guards dismiss', 'Dismissing your active NULL squad')
            expect('Guard ' + recharged_guard + ' removed for ', 30)
            command('item replace entity NullTester inventory.9 with minecraft:air', 'Replaced')
            command('null guards enabled false', 'Null guards disabled')
            expect('Guard ' + two + ' removed for ', 30)
            command('null botcheck ' + two, 'VexBot identity ' + two + ': false')
            # A three-guard squad gets one commander, one general and a soldier stocked with end stone and potions.
            while not client_lines.empty():
                client_lines.get_nowait()
            command('tp NullTester 0.5 100 0.5 0 0', 'Teleported NullTester')
            client_expect('VANILLA_TELEPORT_CONFIRMED 0.5 100 0.5')
            command('null guards count 3', 'applied 3')
            command('null guards enabled true', 'Null guards enabled')
            command('item replace entity NullTester inventory.9 with minecraft:totem_of_undying[minecraft:custom_data={null_arena_totem:true}]', 'Replaced')
            ranked = {}
            for _ in range(3):
                match = expect_match(r'Guard ([A-Za-z0-9_]{1,16}) ready for NullTester \((SOLDIER|GENERAL|COMMANDER)\)', 60)
                ranked[match.group(2)] = match.group(1)
            assert set(ranked) == {'SOLDIER', 'GENERAL', 'COMMANDER'}, ranked
            assert ranked['COMMANDER'] == '_________' and ranked['GENERAL'] in {'____D____', '____C____', '____B____', '____A____'}, ranked
            for rank, material in [('SOLDIER', 'netherite'), ('GENERAL', 'redstone'), ('COMMANDER', 'quartz')]:
                command('data get entity ' + ranked[rank] + ' equipment.chest', 'minecraft:' + material)
            command('data get entity _________ Inventory', 'minecraft:end_stone')
            command('data get entity _________ Inventory', 'minecraft:splash_potion')
            command('data get entity _________ Inventory', 'minecraft:potion')
            command('execute as NullTester run null guards status', 'Your NULL squad: 3 active/pending, 0 lost')
            # Verify non-commander guards march neatly behind NullTester facing forward (yaw ~0, not 180 staring back),
            # and Commander stays on NullTester's right even after switching formations.
            time.sleep(3.0)
            server.stdin.write('data get entity ' + ranked['SOLDIER'] + ' Pos\n'); server.stdin.flush()
            s_pos = expect_match(r'has the following entity data: \[([-\d.]+)d,\s*([-\d.]+)d,\s*([-\d.]+)d\]')
            assert float(s_pos.group(3)) < -0.8, ('Expected soldier behind owner (+Z facing), got z=', s_pos.group(3))
            server.stdin.write('data get entity ' + ranked['SOLDIER'] + ' Rotation\n'); server.stdin.flush()
            s_rot = expect_match(r'has the following entity data: \[([-\d.]+)f,\s*([-\d.]+)f\]')
            s_yaw = ((float(s_rot.group(1)) + 180.0) % 360.0) - 180.0
            assert abs(s_yaw) < 35.0, ('Expected soldier looking forward (~0 deg), got yaw=', s_yaw)
            command('execute as NullTester run null guards formation circle', 'NULL squad formation: circle')
            time.sleep(2.5)
            server.stdin.write('data get entity _________ Pos\n'); server.stdin.flush()
            c_pos = expect_match(r'has the following entity data: \[([-\d.]+)d,\s*([-\d.]+)d,\s*([-\d.]+)d\]')
            cx, cz = float(c_pos.group(1)), float(c_pos.group(3))
            assert cx < 0.0 and ((cx - 0.5) ** 2 + (cz - 0.5) ** 2) ** 0.5 < 3.6, ('Expected Commander still on right in circle formation:', cx, cz)
            command('execute as NullTester run null guards formation ranks', 'NULL squad formation: ranks')
            # Verify guards never target each other (anti-infighting).
            for gname in ranked.values():
                command('nullguardprobe target ' + gname, 'VexBot target ' + gname + ': none')
            # Verify guards traverse owner portals into the Nether, then form a Spoke-style multi-portal cluster when owner is attacked.
            command('execute in minecraft:the_nether run forceload add -16 -16 16 32', 'Marked')
            command('execute in minecraft:the_nether run fill -6 69 4 6 69 18 minecraft:obsidian', 'Successfully filled')
            server.stdin.write('execute in minecraft:the_nether run fill -6 70 4 6 75 18 minecraft:air\n'); server.stdin.flush()
            expect_match(r'Successfully filled|No blocks were filled')
            command('fill 7 100 -1 7 104 2 minecraft:obsidian', 'Successfully filled')
            server.stdin.write('fill 7 101 0 7 103 1 minecraft:air\n'); server.stdin.flush()
            expect_match(r'Successfully filled|No blocks were filled')
            command('setblock 7 101 0 minecraft:fire', 'Changed the block')
            time.sleep(1.0)
            command('execute in minecraft:the_nether run tp NullTester 0.5 70 12.5 0 0', 'Teleported NullTester')
            expect('travelled through portal into minecraft:the_nether for NullTester', 30)
            time.sleep(3.5)
            for gname in ranked.values():
                command('execute in minecraft:the_nether if entity @a[name=' + gname + ',x=0.5,y=70,z=12.5,distance=..24] run say TEST_NETHER_' + gname, 'TEST_NETHER_' + gname)
            server.stdin.write('fill 6 100 -2 8 105 3 minecraft:air\n'); server.stdin.flush()
            expect_match(r'Successfully filled|No blocks were filled')
            # Return NullTester to Overworld leaving the 3 guards in the Nether with no portal there, then attack NullTester.
            while not client_lines.empty():
                client_lines.get_nowait()
            command('execute in minecraft:overworld run tp NullTester 0.5 100 0.5 0 90', 'Teleported NullTester')
            client_expect('VANILLA_TELEPORT_CONFIRMED 0.5 100 0.5')
            command('gamemode survival NullTester', 'Set NullTester')
            server.stdin.write('effect clear NullTester\n'); server.stdin.flush()
            expect_match(r'Removed|has no effects')
            command('effect give NullTester minecraft:instant_health 1 10 true', 'Applied effect')
            command('tp NullHelper 3.5 100 0.5 0 90', 'Teleported NullHelper')
            print('TEST COMMAND: damage NullTester 2 minecraft:player_attack by NullHelper', flush=True)
            server.stdin.write('damage NullTester 2 minecraft:player_attack by NullHelper\n'); server.stdin.flush()
            cluster_match = expect_match(r'Created NULL portal cluster \((\d+) portals\) for NullTester', 20)
            cluster_count = int(cluster_match.group(1))
            assert cluster_count >= 6, ('Expected Spoke-style multi-portal cluster (>=6 portals), got:', cluster_count)
            command('nullguardprobe target _________', 'VexBot target _________: NullHelper')
            command('execute in minecraft:overworld if entity @a[name=_________,x=0.5,y=100,z=0.5,distance=..22] run say TEST_CLUSTER_REINFORCED', 'TEST_CLUSTER_REINFORCED')
            # Keep the second vanilla client as a close spectator for the anvil strike.
            command('gamemode spectator NullHelper', 'Set NullHelper')
            command('tp NullHelper 0.5 145 0.5 0 0', 'Teleported NullHelper')
            command('execute as NullTester run null guards ceasefire', 'NULL squad stopped its current attack')
            command('execute as NullTester run null portals status', f'NULL portals: 1 cluster(s) ({cluster_count} active portals)')
            command('execute as NullTester run null portals clear', 'Cleared 1 NULL portal cluster(s)')
            command('execute as NullTester run null horn', 'Gave Horn of NULL (Dream)')
            command('data get entity NullTester Inventory', 'minecraft:dream_goat_horn')
            command('execute as NullTester run null horn yearn', 'Gave Horn of NULL (Yearn)')
            command('data get entity NullTester Inventory', 'minecraft:yearn_goat_horn')
            command('gamemode creative NullTester', 'Set NullTester')
            command('null guards enabled false', 'Null guards disabled')
            time.sleep(3)
            for name in ranked.values(): command('null botcheck ' + name, 'VexBot identity ' + name + ': false')
            command('item replace entity NullTester inventory.9 with minecraft:air', 'Replaced')
            command('execute as NullTester run null kit commander', 'Gave NULL commander kit')
            command('data get entity NullTester Inventory', 'minecraft:quartz')
            command('data get entity NullTester Inventory', 'minecraft:shield')
            command('data get entity NullTester Inventory', 'minecraft:end_stone')
            command('data get entity NullTester Inventory', 'minecraft:splash_potion')
            # Combat and totem knockback may have moved the observer away from the strike.
            while not client_lines.empty():
                client_lines.get_nowait()
            command('tp NullTester 0.5 100 0.5 0 90', 'Teleported NullTester')
            client_expect('VANILLA_TELEPORT_CONFIRMED 0.5 100 0.5')
            # Dead test bots can drop equipment into the player's hotbar; remove it
            # before giving the rod so the protocol client's selected slot holds it.
            print('TEST COMMAND: clear test drops and inventory', flush=True)
            server.stdin.write('kill @e[type=minecraft:item]\n'); server.stdin.flush()
            expect_match(r'Killed|No entity was found')
            server.stdin.write('clear NullTester\n'); server.stdin.flush()
            expect_match(r'Removed|No items were found')
            command('execute as NullTester run null anvil status', 'Your anvil strikes: 0 queued')
            command('execute as NullTester run null anvil cancel', 'Cancelled 0 queued anvil strikes')
            command('execute as NullTester run null anvil rod', 'Aim at a block')
            # Use a separate nearby spectator so combat knockback and vertical distance
            # cannot move the projectile observer out of entity tracking range.
            helper.stdin.write('watch-strike\n'); helper.stdin.flush()
            def helper_expect(text, timeout=30):
                deadline = time.monotonic() + timeout
                while time.monotonic() < deadline:
                    try: line = helper_lines.get(timeout=1)
                    except queue.Empty:
                        if helper.poll() is not None: raise RuntimeError('Observer client exited')
                        continue
                    if text in line: return
                raise TimeoutError('Observer client did not receive ' + text)
            helper_expect('VANILLA_STRIKE_WATCHING')
            time.sleep(4)
            bot.stdin.write('use\n'); bot.stdin.flush()
            expect('Anvil strike queued at ', 15)
            expect('Anvil strike spawned 45/45 falling blocks', 40)
            helper_expect('VANILLA_FALLING_BLOCK_VISIBLE', 30)
            helper_expect('VANILLA_ANVIL_FALLING', 30)
            command('execute as NullTester run null anvil status', 'cooldown ')
            helper.stdin.write('exit\n'); helper.stdin.flush(); helper.wait(timeout=10)
            command('execute as NullTester run null totem', 'Gave Totem of Null')
            command('execute as NullTester run nullarena totem reset', 'already charged')
            command('execute as NullTester run nullarena portals wave', 'Unleashed NULL portal wave')
            command('execute as NullTester run nullarena portals clear', 'Cleared 1 NULL portal cluster(s)')
            command('data get entity NullTester Inventory', 'minecraft:vanishing_curse')
            command('clear NullTester minecraft:totem_of_undying 0', 'Found 1 matching item(s)')
            bot.stdin.write('exit\n'); bot.stdin.flush()
            bot.wait(timeout=10)
            command('stop', 'Stopping the server')
            server.wait(timeout=60)
            if server.returncode:
                raise RuntimeError('Server returned ' + str(server.returncode))
            print('::notice title=NULL skin integration::' + ' | '.join(skin_events).replace('%', '%25'), flush=True)
            print('Real-server structure tests passed.', flush=True)
        finally:
            if helper is not None and helper.poll() is None:
                helper.kill(); helper.wait()
            if bot is not None and bot.poll() is None:
                bot.kill(); bot.wait()
            if server.poll() is None:
                server.kill(); server.wait()


if __name__ == '__main__':
    main()
