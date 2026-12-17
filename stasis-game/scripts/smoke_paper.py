#!/usr/bin/env python3
"""Real Paper 1.21.11 end-to-end test for StasisGame, driven by two protocol-level bots.

Covers: start (border, scatter, kit, chambers built), a bot pressing another player's chamber button
(owner really gets pulled), player block placement rollback, /stasis end (blocks, border, inventories,
positions restored), clean shutdown mid-game, and kill -9 crash recovery from session.yml.
Every check talks to the real server; nothing is mocked.
"""
import hashlib, json, os, queue, re, shutil, signal, subprocess, threading, time, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPO = ROOT.parent
RUN = Path('/tmp/stasis-runtime')
PORT = 25592
JAR = ROOT / 'target' / 'StasisGame-1.1.0.jar'
results = {}


def get(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'ArenaStasisVerification/1.0 (CI testing)'})
    with urllib.request.urlopen(req, timeout=90) as r:
        return r.read()


def setup():
    if RUN.exists():
        shutil.rmtree(RUN)
    RUN.mkdir()
    builds = json.loads(get('https://fill.papermc.io/v3/projects/paper/versions/1.21.11/builds'))
    if isinstance(builds, dict):
        builds = builds.get('builds', [])
    build = max(builds, key=lambda b: b['id'])
    dl = build['downloads']['server:default']
    data = get(dl['url'])
    expected = dl.get('checksums', {}).get('sha256')
    assert isinstance(expected, str) and len(expected) == 64, 'Paper API must provide SHA-256'
    assert hashlib.sha256(data).hexdigest() == expected, 'Paper jar checksum mismatch'
    (RUN / 'paper.jar').write_bytes(data)
    (RUN / 'eula.txt').write_text('eula=true\n')
    (RUN / 'server.properties').write_text(
        f'server-ip=127.0.0.1\nserver-port={PORT}\nonline-mode=false\nspawn-protection=0\nview-distance=4\n'
        'simulation-distance=4\nlevel-seed=20261203\ndifficulty=peaceful\nmax-players=4\npvp=true\n'
        # protocol bots don't simulate gravity/collisions; without this Paper may kick them for "floating"
        'allow-flight=true\n'
        'motd=Disposable StasisGame CI test\n')
    (RUN / 'bukkit.yml').write_text('settings:\n  allow-end: false\n  allow-nether: false\n  update-folder: update\n')
    (RUN / 'plugins').mkdir()
    shutil.copy2(JAR, RUN / 'plugins' / 'StasisGame.jar')
    results['paper_build'] = build['id']
    results['paper_sha256'] = expected


SERVERS = []


class Server:
    def __init__(self):
        SERVERS.append(self)
        self.p = subprocess.Popen(['java', '-Xms512M', '-Xmx2G', '-jar', 'paper.jar', '--nogui'], cwd=RUN,
                                  stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
        self.lines, self.q = [], queue.Queue()
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for line in self.p.stdout:
            self.lines.append(line)
            self.q.put(line)
            print('[server] ' + line, end='', flush=True)
        self.q.put(None)

    def drain(self):
        while True:
            try:
                self.q.get_nowait()
            except queue.Empty:
                return

    def wait(self, pattern, seconds=240):
        rx = re.compile(pattern)
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            try:
                line = self.q.get(timeout=1)
            except queue.Empty:
                if self.p.poll() is not None:
                    raise RuntimeError(f'server exited ({self.p.returncode}) while waiting for {pattern}')
                continue
            if line is None:
                raise RuntimeError(f'server output ended while waiting for {pattern}')
            m = rx.search(line)
            if m:
                return m
        raise RuntimeError('timed out waiting for ' + pattern)

    def wait_log(self, pattern, mark=0, seconds=60):
        """Like wait(), but searches the full log history from line `mark` (immune to drain())."""
        rx = re.compile(pattern)
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            for line in self.lines[mark:]:
                m = rx.search(line)
                if m:
                    return m
            time.sleep(0.5)
        raise RuntimeError('timed out waiting for ' + pattern)

    def cmd(self, text):
        self.p.stdin.write(text + '\n')
        self.p.stdin.flush()

    def ask(self, text, pattern, seconds=30):
        self.drain()
        self.cmd(text)
        return self.wait(pattern, seconds)

    def test(self, text):
        """Runs an `execute if ...` console test and returns True/False."""
        m = self.ask(text, r'Test (passed|failed)')
        return m.group(1) == 'passed'

    def border(self):
        return float(self.ask('worldborder get', r'currently ([\d.]+) block').group(1))

    def log(self):
        return ''.join(self.lines)


class Bot:
    def __init__(self, name):
        self.name = name
        self.p = subprocess.Popen(['node', str(ROOT / 'scripts' / 'bot.cjs'), str(PORT), name], stdin=subprocess.PIPE,
                                  stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
        self.q = queue.Queue()
        self.pos = None
        self.chat = []
        self.lines = []
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for line in self.p.stdout:
            print(f'[{self.name}] ' + line, end='', flush=True)
            self.lines.append(line)
            if line.startswith('BOT_POS'):
                self.pos = tuple(float(v) for v in line.split()[1:4])
            if line.startswith('BOT_CHAT'):
                self.chat.append(line)
            self.q.put(line)

    def wait(self, pattern, seconds=60):
        rx = re.compile(pattern)
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            try:
                line = self.q.get(timeout=1)
            except queue.Empty:
                continue
            m = rx.search(line)
            if m:
                return m
        raise RuntimeError(f'{self.name}: timed out waiting for {pattern}')

    def wait_near(self, x, y, z, seconds=30, tolerance=1.0):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            if self.pos and abs(self.pos[0] - x) <= tolerance and abs(self.pos[1] - y) <= tolerance and abs(self.pos[2] - z) <= tolerance:
                return self.pos
            time.sleep(0.2)
        raise RuntimeError(f'{self.name} never arrived near {x} {y} {z} (last {self.pos})')

    def send(self, text):
        self.p.stdin.write(text + '\n')
        self.p.stdin.flush()

    def close(self):
        if self.p.poll() is None:
            try:
                self.send('exit')
                self.p.wait(timeout=10)
            except Exception:
                self.p.kill()


def check(name, ok, detail=''):
    results[name] = bool(ok)
    print(f'CHECK {name}: {"OK" if ok else "FAIL"} {detail}', flush=True)
    assert ok, f'{name} failed {detail}'


def join(server, names):
    bots = {}
    for n in names:
        bots[n] = Bot(n)
        server.wait(rf'{n} joined the game', 60)
        bots[n].wait('BOT_POS', 60)
    time.sleep(2)
    return bots


def parse_chambers(text):
    out = {}
    for m in re.finditer(r'STASIS_CHAMBER (\w+) base=(-?\d+),(-?\d+),(-?\d+) button=(-?\d+),(-?\d+),(-?\d+) arrival=(-?\d+),(-?\d+),(-?\d+)', text):
        v = [int(x) for x in m.groups()[1:]]
        out[m.group(1)] = {'base': v[0:3], 'button': v[3:6], 'arrival': v[6:9]}
    return out


def start_game(server, bots):
    server.drain()
    mark = len(server.lines)
    server.cmd('stasis start')
    server.wait(r'STASIS_STARTED .* players=(\d+) chambers=(\d+)', 180)
    time.sleep(1)
    text = ''.join(server.lines[mark:])
    return text, parse_chambers(text)


def round_one(server):
    bots = join(server, ['Alpha', 'Bravo'])
    alpha, bravo = bots['Alpha'], bots['Bravo']
    home = alpha.pos
    server.ask('give Alpha minecraft:dirt 5', r'Gave 5')
    server.ask('give Bravo minecraft:stick 3', r'Gave 3')
    check('pre_alpha_has_dirt', server.test('execute if items entity Alpha container.* minecraft:dirt'))
    border_before = server.border()
    results['border_before'] = border_before

    text, chambers = start_game(server, bots)
    m = re.search(r'STASIS_STARTED world=\S+ center=(-?\d+),(-?\d+) size=(\d+) players=(\d+) chambers=(\d+)', text)
    cx, cz = int(m.group(1)), int(m.group(2))
    check('start_two_players_two_chambers', m.group(4) == '2' and m.group(5) == '2', m.group(0))
    check('border_is_700', server.border() == 700.0)
    scatters = {s.group(1): (int(s.group(2)), int(s.group(3)), int(s.group(4)))
                for s in re.finditer(r'STASIS_SCATTER (\w+) (-?\d+) (-?\d+) (-?\d+)', text)}
    inside = all(cx - 350 + 12 <= x <= cx + 349 - 12 and cz - 350 + 12 <= z <= cz + 349 - 12 for x, _, z in scatters.values())
    check('scatter_inside_arena', len(scatters) == 2 and inside, str(scatters))
    for n, (x, y, z) in scatters.items():
        bots[n].wait_near(x + 0.5, y, z + 0.5, 30)
    check('bots_really_scattered', True)
    for n, (x, y, z) in scatters.items():
        check(f'{n}_spot_dry', server.test(f'execute unless block {x} {y - 1} {z} #minecraft:air unless block {x} {y - 1} {z} minecraft:water unless block {x} {y - 1} {z} minecraft:lava')
              and server.test(f'execute unless block {x} {y} {z} minecraft:water unless block {x} {y} {z} minecraft:lava unless block {x} {y + 1} {z} minecraft:water'))
    inside_c = all(cx - 350 <= c['base'][0] <= cx + 349 and cz - 350 <= c['base'][2] <= cz + 349 for c in chambers.values())
    check('chambers_inside_arena', len(chambers) == 2 and inside_c, str(chambers))

    a = chambers['Alpha']
    bx, by, bz = a['base']
    server.ask(f'forceload add {bx} {bz}', r'(?i)force ?load|Marked chunk', 30)
    time.sleep(2)
    check('chamber_soul_sand', server.test(f'execute if block {bx} {by} {bz} minecraft:soul_sand'))
    check('chamber_bubble_column', server.test(f'execute if block {bx} {by + 1} {bz} minecraft:bubble_column'))
    check('chamber_trapdoor_open', server.test(f'execute if block {bx} {by + 3} {bz} minecraft:iron_trapdoor[open=true,waterlogged=true]'))
    check('chamber_button', server.test('execute if block {} {} {} minecraft:polished_blackstone_button'.format(*a['button'])))
    check('chamber_pearl_display', server.test(f'execute if entity @e[type=minecraft:item_display,x={bx}.5,y={by + 2},z={bz}.5,distance=..1.5]'))

    check('kit_sword', server.test('execute if items entity Alpha container.* minecraft:diamond_sword[minecraft:enchantments~[{enchantments:"minecraft:sharpness",levels:4}]]'))
    check('kit_axe', server.test('execute if items entity Alpha container.* minecraft:diamond_axe[minecraft:enchantments~[{enchantments:"minecraft:sharpness",levels:3}]]'))
    check('kit_shield', server.test('execute if items entity Alpha container.* minecraft:shield[minecraft:enchantments~[{enchantments:"minecraft:mending"},{enchantments:"minecraft:unbreaking",levels:3}]]'))
    # random armour: at least diamond Protection II, at least one netherite piece, and what's worn matches the roll
    armor_logs = dict(re.findall(r'STASIS_ARMOR (\w+) ([^\r\n]+)', text))
    check('armor_rolled_for_both', set(armor_logs) == {'Alpha', 'Bravo'}, str(armor_logs))
    slots = {'helmet': 'armor.head', 'chestplate': 'armor.chest', 'leggings': 'armor.legs', 'boots': 'armor.feet'}
    for who, line in armor_logs.items():
        pieces = re.findall(r'(diamond|netherite)_(helmet|chestplate|leggings|boots):prot(\d)', line)
        ok = len(pieces) == 4 and any(mat == 'netherite' for mat, _, _ in pieces) and all(2 <= int(lv) <= 3 for _, _, lv in pieces)
        for mat, piece, lv in pieces:
            ok = ok and server.test(f'execute if items entity {who} {slots[piece]} minecraft:{mat}_{piece}'
                                    f'[minecraft:enchantments~[{{enchantments:"minecraft:protection",levels:{lv}}}]]')
        check(f'{who}_random_armor_min_diamond_prot2', ok, line)
    results['armor_rolls'] = armor_logs
    check('kit_offhand_totem', server.test('execute if items entity Alpha weapon.offhand minecraft:totem_of_undying'))
    counts = {}
    for item in ['golden_apple', 'cobweb', 'tnt', 'water_bucket', 'totem_of_undying', 'experience_bottle', 'wind_charge']:
        mm = server.ask(f'execute if items entity Alpha container.* minecraft:{item}', r'Test (passed|failed)(?:[.,] [Cc]ount: (\d+))?')
        counts[item] = int(mm.group(2) or 0)
    potions = server.ask('execute if items entity Alpha container.* minecraft:potion[minecraft:potion_contents~"minecraft:long_strength"]',
                         r'Test (passed|failed)(?:[.,] [Cc]ount: (\d+))?')
    speed = server.ask('execute if items entity Alpha container.* minecraft:potion[minecraft:potion_contents~"minecraft:long_swiftness"]',
                       r'Test (passed|failed)(?:[.,] [Cc]ount: (\d+))?')
    counts['strength_8min'] = int(potions.group(2) or 0)
    counts['speed'] = int(speed.group(2) or 0)
    km = re.search(r'STASIS_KIT Alpha extras=\[([^\]]*)\]', text)
    extras = [e.strip() for e in km.group(1).split(',') if e.strip()] if km else []
    check('kit_twelve_random_extras', len(extras) == 12 and len(set(extras)) == 12, str(extras))
    for e in extras:  # random extras may add golden apples / a totem on top of the fixed kit
        n, item = e.split('x ', 1)
        if item in counts:
            counts[item] -= int(n)
    check('kit_counts', counts == {'golden_apple': 16, 'cobweb': 32, 'tnt': 4, 'water_bucket': 3, 'totem_of_undying': 1,
                                   'experience_bottle': 32, 'wind_charge': 16, 'strength_8min': 3, 'speed': 2}, str(counts))
    check('kit_replaced_real_inventory', not server.test('execute if items entity Alpha container.* minecraft:dirt'))

    # Bravo walks up to Alpha's chamber, places a cobweb (player change), then presses the button.
    ax, ay, az = a['arrival']
    server.ask(f'tp Bravo {ax}.5 {ay} {az}.5 180 0', r'Teleported Bravo')
    bravo.wait_near(ax + 0.5, ay, az + 0.5, 30)
    time.sleep(1.5)
    # chambers can be built into a hillside, so make sure the target space is empty first (setblock fires no events)
    target_free = server.test(f'execute if block {bx} {by + 4} {bz + 1} #minecraft:air')
    print(f'DIAG cobweb target free before setblock: {target_free}', flush=True)
    server.ask(f'setblock {bx} {by + 4} {bz + 1} minecraft:air', r'Changed the block|Could not set the block', 15)
    bravo.send('slot 4')
    time.sleep(0.5)
    bravo.send(f'click {bx} {by + 3} {bz + 1} up')
    time.sleep(1.5)
    for line in bravo.lines[-12:]:
        print('DIAG bravo ' + line.rstrip()[:200], flush=True)
    check('player_place_cobweb', server.test(f'execute if block {bx} {by + 4} {bz + 1} minecraft:cobweb'))
    server.drain()
    bravo.send('click {} {} {} south'.format(*a['button']))
    server.wait(r'STASIS_PULLED Alpha by Bravo', 20)
    pulled_to = alpha.wait_near(ax + 0.5, ay, az + 0.5, 20)
    check('button_pulls_owner', True, f'Alpha now at {pulled_to}')
    check('trapdoor_closed_after_pull', server.test(f'execute if block {bx} {by + 3} {bz} minecraft:iron_trapdoor[open=false]'))
    time.sleep(0.5)
    before = len(bravo.chat)
    bravo.send('click {} {} {} south'.format(*a['button']))
    time.sleep(2)
    check('second_press_already_used', any('already used' in c for c in bravo.chat[before:]), str(bravo.chat[before:]))
    check('chamber_unbreakable', server.test('execute if block {} {} {} minecraft:polished_blackstone_button'.format(*a['button'])))

    # Someone wins -> winner's reward dialog with 3 of 40 items; the pick only counts for the NEXT game.
    server.drain()
    server.cmd('kill Bravo')
    w = server.wait(r'STASIS_WINNER (\w+)', 30)
    check('winner_announced', w.group(1) == 'Alpha', w.group(0))
    off = server.wait(r'STASIS_REWARD_OFFER Alpha pool=(\d+) options=([^\r\n]+)', 15)
    opts = off.group(2).strip().split('|')
    check('reward_offer_3_of_40', off.group(1) == '40' and len(opts) == 3 and len(set(opts)) == 3, off.group(0))
    server.wait(r'STASIS_REWARD_DIALOG Alpha', 15)
    check('reward_dialog_shown', True)
    time.sleep(2)
    check('winner_client_ok_after_dialog', not any(('BOT_END' in l or 'BOT_KICKED' in l or 'BOT_DISCONNECT' in l) for l in alpha.lines),
          str([l for l in alpha.lines if 'BOT_ERROR' in l][-3:]))
    server.cmd('stasis reward choose Alpha 2')
    ch = server.wait(r'STASIS_REWARD_CHOSEN Alpha ([^\r\n]+?) nextGameOnly=(\w+)', 15)
    check('reward_saved_for_next_game', ch.group(2) == 'true' and ch.group(1).strip() == opts[1].strip(), ch.group(0))
    results['reward_choice'] = ch.group(1).strip()
    time.sleep(1)
    again = server.ask('stasis reward choose Alpha 1', r'Alpha has no reward to pick|STASIS_REWARD_CHOSEN[^\r\n]*')
    check('reward_not_offered_twice', 'no reward' in again.group(0), again.group(0))

    server.drain()
    server.cmd('stasis end')
    end = server.wait(r'STASIS_ENDED restoredBlocks=(\d+) removedEntities=(\d+) players=(\d+) pending=(\d+)', 60)
    check('end_restored_both_players', end.group(3) == '2' and end.group(4) == '0', end.group(0))
    time.sleep(2)
    check('border_restored', server.border() == border_before, str(border_before))
    check('chamber_removed', not server.test('execute if block {} {} {} minecraft:polished_blackstone_button'.format(*a['button']))
          and not server.test(f'execute if block {bx} {by} {bz} minecraft:soul_sand'))
    check('player_cobweb_rolled_back', not server.test(f'execute if block {bx} {by + 4} {bz + 1} minecraft:cobweb'))
    check('pearl_display_removed', not server.test('execute if entity @e[type=minecraft:item_display]'))
    server.ask('forceload remove all', r'(?i)force ?load|Unmarked', 30)
    check('inventory_restored', server.test('execute if items entity Alpha container.* minecraft:dirt')
          and server.test('execute if items entity Bravo container.* minecraft:stick')
          and not server.test('execute if items entity Alpha container.* minecraft:diamond_sword')
          and not server.test('execute if items entity Alpha armor.chest *'))
    alpha.wait_near(home[0], home[1], home[2], 20, tolerance=1.5)
    check('position_restored', True, f'home {home}')
    reward_item = results['reward_choice'].split()[0].lower()
    check('reward_not_in_real_inventory', not server.test(f'execute if items entity Alpha container.* minecraft:{reward_item}'), reward_item)
    rewards_file = RUN / 'plugins' / 'StasisGame' / 'rewards.yml'
    check('reward_saved_to_disk', rewards_file.exists() and 'next-game' in rewards_file.read_text())
    results['restored_blocks'] = int(end.group(1))
    return bots, home


def main():
    setup()
    server = Server()
    server.wait(r'STASIS_READY', 300)
    server.wait(r'Done \(', 300)
    check('enable_ok', 'Error occurred while enabling StasisGame' not in server.log())
    nobody = server.ask('stasis start', r'\[Stasis\] (No players.*)')
    check('start_refuses_empty_server', bool(nobody))
    bots, home = round_one(server)

    # Round 2: border shrinks (delay shortened from 5 min for the test), then the server stops mid-game
    # -> plugin must put everything back on disable, including the shrunk border.
    cfg = RUN / 'plugins' / 'StasisGame' / 'config.yml'
    text_cfg = cfg.read_text()
    check('default_shrink_after_5_minutes', 'delay-seconds: 300' in text_cfg)
    text_cfg = text_cfg.replace('delay-seconds: 300', 'delay-seconds: 5').replace('shrink-seconds: 300', 'shrink-seconds: 40')
    cfg.write_text(text_cfg)
    server.ask('stasis reload', r'Config reloaded')
    shrink_mark = len(server.lines)
    text2, _ = start_game(server, bots)
    check('border_700_again', server.border() == 700.0)
    ap = re.search(r'STASIS_REWARD_APPLIED Alpha ([^\r\n]+)', text2)
    reward_item = results['reward_choice'].split()[0].lower()
    check('reward_in_next_game_kit', ap is not None and ap.group(1).strip() == results['reward_choice']
          and server.test(f'execute if items entity Alpha container.* minecraft:{reward_item}'), ap.group(0) if ap else text2[-400:])
    check('bravo_got_no_bonus', 'STASIS_REWARD_APPLIED Bravo' not in text2)
    rewards_file = RUN / 'plugins' / 'StasisGame' / 'rewards.yml'
    check('reward_used_up_after_one_game', not rewards_file.exists() or 'next-game' not in rewards_file.read_text())
    sh = server.wait_log(r'STASIS_BORDER_SHRINK from=(\d+) to=(\d+) seconds=(\d+)', shrink_mark, 30)
    time.sleep(6)
    size_now = server.border()
    check('border_shrinking', sh.group(1) == '700' and sh.group(2) == '100' and 100.0 < size_now < 690.0, f'{sh.group(0)} now={size_now}')
    results['border_during_shrink'] = size_now
    server.drain()
    server.cmd('stop')
    server.wait(r'STASIS_ENDED', 90)
    server.p.wait(timeout=120)
    check('clean_stop_exit_code', server.p.returncode == 0)
    for b in bots.values():
        b.close()
    shutdown_log = server.log()
    results['shutdown_restored_online_players'] = 'STASIS_RESTORED Alpha' in shutdown_log.split('Stopping server')[-1]

    # Round 3: restart, check nothing leaked, then kill -9 mid-game and recover.
    server = Server()
    server.wait(r'Done \(', 300)
    check('no_stale_session_after_clean_stop', not (RUN / 'plugins' / 'StasisGame' / 'session.yml').exists() or 'pending' in
          (RUN / 'plugins' / 'StasisGame' / 'session.yml').read_text())
    check('border_after_clean_stop', server.border() == results['border_before'])
    bots = join(server, ['Alpha', 'Bravo'])
    time.sleep(1)
    check('rejoin_inventory_is_real', server.test('execute if items entity Alpha container.* minecraft:dirt')
          and not server.test('execute if items entity Alpha container.* minecraft:diamond_sword'))
    text, chambers = start_game(server, bots)
    button = chambers['Alpha']['button']
    server.ask('forceload add {} {}'.format(button[0], button[2]), r'(?i)force ?load|Marked chunk', 30)
    server.ask('save-all flush', r'Saved the game', 120)
    time.sleep(3)
    session = RUN / 'plugins' / 'StasisGame' / 'session.yml'
    check('session_persisted', session.exists() and 'active: true' in session.read_text())
    os.kill(server.p.pid, signal.SIGKILL)
    server.p.wait(timeout=30)
    for b in bots.values():
        b.close()

    server = Server()
    rec = server.wait(r'STASIS_RECOVERED blocks=(\d+) pending=(\d+)', 300)
    server.wait(r'Done \(', 300)
    check('crash_recovered', int(rec.group(1)) > 0 and rec.group(2) == '2', rec.group(0))
    server.ask('forceload add {} {}'.format(button[0], button[2]), r'(?i)force ?load|Marked chunk|already', 30)
    time.sleep(1)
    check('crash_border_restored', server.border() == results['border_before'])
    check('crash_chamber_removed', not server.test('execute if block {} {} {} minecraft:polished_blackstone_button'.format(*button)))
    server.drain()
    bots = {'Alpha': Bot('Alpha')}
    server.wait(r'STASIS_RESTORED Alpha', 60)
    time.sleep(2)
    check('crash_inventory_restored_on_join', server.test('execute if items entity Alpha container.* minecraft:dirt')
          and not server.test('execute if items entity Alpha container.* minecraft:diamond_sword'))
    bots['Alpha'].wait_near(home[0], home[1], home[2], 20, tolerance=1.5)
    check('crash_position_restored_on_join', True)
    bots['Alpha'].close()
    server.cmd('stop')
    server.p.wait(timeout=120)
    log = server.log()
    everything = log + shutdown_log
    check('no_plugin_exceptions', 'at dev.arena.stasis' not in everything and 'Could not pass event' not in everything)

    results.update(source_commit=os.environ.get('GITHUB_SHA', 'unknown'),
                   ci_run_url='https://github.com/' + os.environ.get('GITHUB_REPOSITORY', '') + '/actions/runs/' + os.environ.get('GITHUB_RUN_ID', ''),
                   plugin_sha256=hashlib.sha256(JAR.read_bytes()).hexdigest(), paper_version='1.21.11')
    (RUN / 'verification.json').write_text(json.dumps(results, indent=2) + '\n')
    print('STASIS_SMOKE_PASS ' + json.dumps(results), flush=True)


if __name__ == '__main__':
    try:
        main()
    except Exception:
        if SERVERS:
            for line in SERVERS[-1].lines[-30:]:
                print('DIAG ' + line.rstrip()[-300:], flush=True)
        raise
