#!/usr/bin/env python3
"""Real Paper 1.21.11 end-to-end test for ApexPvP, driven by two protocol-level bots.

Covers: clean enable (48 kits, fallback arenas for every tag), procedural arena scores, lobby hotbar and adventure mode,
a /duel + /accept match in the arena world with the kit layout applied, lethal-hit interception ending a BO1,
return to lobby, a ranked queue match changing Elo once, every player command running without errors,
/apexpvp reload, a clean shutdown and the SQLite rows written by the async storage.
Nothing is mocked: every check talks to the real server or reads the real data.db.
"""
import hashlib, json, queue, re, shutil, sqlite3, subprocess, threading, time, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RUN = Path('/tmp/apex-runtime')
PORT = 25593
_jars = sorted(p for p in (ROOT / 'build' / 'libs').glob('ApexPvP-*.jar') if not p.name.endswith('-plain.jar'))
JAR = _jars[0] if _jars else ROOT / 'build' / 'libs' / 'ApexPvP-2.5.0.jar'
results = {}


def get(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'ApexPvPVerification/1.0 (CI testing)'})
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
    expected = dl['checksums']['sha256']
    assert hashlib.sha256(data).hexdigest() == expected, 'Paper jar checksum mismatch'
    (RUN / 'paper.jar').write_bytes(data)
    (RUN / 'eula.txt').write_text('eula=true\n')
    (RUN / 'server.properties').write_text(
        f'server-ip=127.0.0.1\nserver-port={PORT}\nonline-mode=false\nenforce-secure-profile=false\nspawn-protection=0\n'
        'view-distance=4\nsimulation-distance=4\nlevel-seed=20261203\nmax-players=4\npvp=true\nallow-flight=true\n'
        'motd=Disposable ApexPvP CI test\n')
    (RUN / 'bukkit.yml').write_text('settings:\n  allow-end: false\n  allow-nether: false\n')
    (RUN / 'plugins').mkdir()
    shutil.copy2(JAR, RUN / 'plugins' / 'ApexPvP.jar')
    results['paper_build'] = build['id']


class Server:
    def __init__(self):
        self.p = subprocess.Popen(['java', '-Xms1G', '-Xmx2G', '-jar', 'paper.jar', '--nogui'], cwd=RUN, stdin=subprocess.PIPE,
                                  stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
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
                    raise RuntimeError(f'server exited while waiting for {pattern}')
                continue
            if line is None:
                raise RuntimeError(f'server output ended while waiting for {pattern}')
            m = rx.search(line)
            if m:
                return m
        raise RuntimeError('timed out waiting for ' + pattern)

    def wait_log(self, pattern, mark=0, seconds=60):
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
        return self.ask(text, r'Test (passed|failed)').group(1) == 'passed'

    def since(self, mark):
        return ''.join(self.lines[mark:])


class Bot:
    def __init__(self, name):
        self.name = name
        self.p = subprocess.Popen(['node', str(ROOT / 'scripts' / 'bot.cjs'), str(PORT), name], stdin=subprocess.PIPE,
                                  stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
        self.lines, self.q, self.pos = [], queue.Queue(), None
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for line in self.p.stdout:
            print(f'[{self.name}] ' + line, end='', flush=True)
            self.lines.append(line)
            if line.startswith('BOT_POS'):
                self.pos = tuple(float(v) for v in line.split()[1:4])
            self.q.put(line)

    def wait(self, pattern, seconds=60):
        rx = re.compile(pattern)
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            try:
                line = self.q.get(timeout=1)
            except queue.Empty:
                continue
            if rx.search(line):
                return line
        raise RuntimeError(f'{self.name}: timed out waiting for {pattern}')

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


SERVER = []
BOTS = []


def check(name, ok, detail=''):
    results[name] = bool(ok)
    print(f'CHECK {name}: {"OK" if ok else "FAIL"} {detail}', flush=True)
    if not ok:
        for b in BOTS:
            for l in b.lines[-15:]:
                print(f'DIAG [{b.name}] ' + l.rstrip()[:240], flush=True)
    if not ok and SERVER:
        log = SERVER[0].since(0).splitlines()
        hits = [i for i, l in enumerate(log) if re.search(r'(WARN\]|ERROR\]).*(ApexPvP|apexpvp)|ERROR\]: (Could not|Error occurred)|Exception|Caused by|^\s*at com\.apexpvp', l)]
        shown = set()
        for i in hits[:25]:
            for j in range(i, min(len(log), i + 3)):
                if j not in shown:
                    shown.add(j)
                    print('DIAG ' + log[j][:260], flush=True)
    assert ok, f'{name} failed {detail}'


ERR = re.compile(r'(Exception|Error|SEVERE|Could not pass event|An internal error occurred|Unhandled exception)')


def errors(text):
    bad = []
    for line in text.splitlines():
        stripped = line.strip()
        if (ERR.search(line) and ('ApexPvP' in line or 'com.apexpvp' in line)) or stripped.startswith('at com.apexpvp'):
            bad.append(stripped)
    return bad


def in_arena(server, name):
    return server.test(f'execute in minecraft:apexpvp_arenas if entity @a[name={name},distance=0..]')


def wait_until(fn, seconds, step=0.5):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if fn():
            return True
        time.sleep(step)
    return False


def main():
    setup()
    server = Server()
    SERVER.append(server)
    m = server.wait(r'ApexPvP enabled: (\d+) kits, (\d+) arenas', 300)
    server.wait(r'Done \(', 300)
    kits, arenas = int(m.group(1)), int(m.group(2))
    check('enabled_48_kits', kits == 48, m.group(0))
    check('sqlite_storage', 'Storage: SQLite' in server.since(0))
    pretty = ['Flat', 'Flat Bedrock', 'Sumo', 'Mace', 'Mace Sky', 'UHC', 'SMP', 'Mole', 'Terrain']
    listing = ''
    deadline = time.monotonic() + 240
    while time.monotonic() < deadline:
        mark = len(server.lines)
        server.cmd('apexpvp arena list')
        time.sleep(3)
        listing = server.since(mark)
        if all(re.search(rf'{t}: ', listing) for t in pretty):
            break
    results['arena_list'] = [l.split(']: ', 1)[-1].strip() for l in listing.splitlines() if ': ' in l]
    for t in pretty:
        check(f'fallback_arena_{t.replace(" ", "_")}', re.search(rf'{t}: ', listing), '')
    scores = {}
    for tag in ['FLAT', 'FLAT_BEDROCK', 'SUMO']:
        mm = server.ask(f'apexpvp schem score builtin:{tag}', r'(\d+)/100', 60)
        scores[tag] = int(mm.group(1))
    results['builtin_scores'] = scores
    check('builtin_scores_at_least_70', all(v >= 70 for v in scores.values()), str(scores))

    mark = len(server.lines)
    alpha, bravo = Bot('Alpha'), Bot('Bravo')
    BOTS.extend([alpha, bravo])
    server.wait_log(r'Alpha\[/[\d.:]+\] logged in', mark, 180)
    server.wait_log(r'Bravo\[/[\d.:]+\] logged in', mark, 180)
    alpha.wait('BOT_POS', 60)
    bravo.wait('BOT_POS', 60)
    time.sleep(3)
    check('lobby_adventure', server.test('execute if entity @a[name=Alpha,gamemode=adventure]'))
    for slot, item in [(0, 'compass'), (1, 'iron_sword'), (2, 'spyglass'), (4, 'book'), (6, 'name_tag'), (7, 'player_head'), (8, 'comparator')]:
        check(f'lobby_hotbar_{slot}_{item}', server.test(f'execute if items entity Alpha hotbar.{slot} minecraft:{item}'))

    # ---- casual duel, BO1 sword
    mark = len(server.lines)
    alpha.send('/duel Bravo sword bo1')
    bravo.wait(r'BOT_CHAT.*challenged you', 20)
    bravo.send('/accept Alpha')
    check('duel_started_in_arena', wait_until(lambda: in_arena(server, 'Alpha') and in_arena(server, 'Bravo'), 30))
    lst = server.ask('apexpvp match list', r'#\d+ .*', 15).group(0)
    check('match_listed', 'sword' in lst, lst)
    check('kit_sword_sharp5', server.test('execute if items entity Alpha container.* minecraft:diamond_sword[minecraft:enchantments~[{enchantments:"minecraft:sharpness",levels:5}]]'))
    check('kit_armour_diamond', server.test('execute if items entity Alpha armor.chest minecraft:diamond_chestplate'))
    check('survival_in_match', server.test('execute if entity @a[name=Alpha,gamemode=survival]'))
    alpha.wait(r'BOT_TITLE.*FIGHT', 60)
    check('countdown_fight_title', True)
    time.sleep(1)
    server.cmd('kill Bravo')
    hp = server.ask('data get entity Bravo Health', r'entity data: ([\d.]+)f', 10)
    check('lethal_hit_intercepted', float(hp.group(1)) > 0, 'Bravo health ' + hp.group(1))
    check('match_finished', wait_until(lambda: 'No matches running' in server.ask('apexpvp match list', r'(No matches running|#\d+)', 10).group(0), 30))
    check('back_in_lobby', wait_until(lambda: not in_arena(server, 'Alpha') and server.test('execute if items entity Alpha hotbar.0 minecraft:compass'), 20))
    check('no_errors_casual', not errors(server.since(mark)), str(errors(server.since(mark))[:5]))

    # ---- elytra duel: the elytra is worn (not overwritten by a chestplate)
    mark = len(server.lines)
    alpha.send('/duel Bravo elytra-mace bo1')
    bravo.wait(r'BOT_CHAT.*challenged you', 20)
    bravo.send('/accept Alpha')
    check('elytra_duel_started', wait_until(lambda: in_arena(server, 'Alpha') and in_arena(server, 'Bravo'), 30))
    check('kit_elytra_worn', server.test('execute if items entity Alpha armor.chest minecraft:elytra'))
    alpha.wait(r'BOT_TITLE.*FIGHT', 60)
    time.sleep(1)
    server.cmd('kill Bravo')
    check('elytra_match_finished', wait_until(lambda: 'No matches running' in server.ask('apexpvp match list', r'(No matches running|#\d+)', 10).group(0), 30))
    check('no_errors_elytra', not errors(server.since(mark)), str(errors(server.since(mark))[:5]))

    # ---- ranked queue, BO1 sword
    mark = len(server.lines)
    alpha.send('/queue ranked sword')
    bravo.send('/queue ranked sword')
    check('ranked_queue_matched', wait_until(lambda: in_arena(server, 'Alpha') and in_arena(server, 'Bravo'), 60))
    alpha.wait(r'BOT_TITLE.*FIGHT', 60)
    time.sleep(1)
    server.cmd('kill Alpha')
    check('ranked_finished', wait_until(lambda: 'No matches running' in server.ask('apexpvp match list', r'(No matches running|#\d+)', 10).group(0), 30))
    time.sleep(4)
    check('no_errors_ranked', not errors(server.since(mark)), str(errors(server.since(mark))[:5]))

    # ---- every player command runs cleanly
    mark = len(server.lines)
    for c in ['/profile', '/stats Alpha', '/tier', '/leaderboard', '/lb sword', '/top', '/settings', '/ping', '/ping Alpha', '/queue',
              '/spectate', '/party', '/party create', '/party invite Alpha', '/p leave', '/hi', '/healthindicators', '/fastcrystal',
              '/fastcrystal', '/inv', '/rematch', '/decline', '/leave', '/hub', '/lobby', '/kiteditor', '/editkit sword', '/hub']:
        bravo.send(c)
        time.sleep(1.2)
    time.sleep(2)
    text = server.since(mark)
    dialogs = sum(1 for l in bravo.lines if l.startswith('BOT_DIALOG'))
    results['dialogs_opened'] = dialogs
    check('dialogs_shown', dialogs >= 3, str(dialogs))
    check('kit_editor_window', any(l.startswith('BOT_WINDOW') for l in bravo.lines))
    check('no_errors_commands', not errors(text), str(errors(text)[:5]))

    mark = len(server.lines)
    server.ask('apexpvp reload', r'Reloaded', 30)
    server.cmd('apexpvp info')
    time.sleep(2)
    check('no_errors_reload', not errors(server.since(mark)), str(errors(server.since(mark))[:5]))

    alpha.close()
    bravo.close()
    time.sleep(2)
    server.cmd('stop')
    server.p.wait(timeout=120)
    log = server.since(0)
    check('clean_disable', 'Disabling ApexPvP' in log)
    check('no_errors_overall', not errors(log), str(errors(log)[:8]))

    db = sqlite3.connect(RUN / 'plugins' / 'ApexPvP' / 'data.db')
    players = db.execute('select name, wins, losses, matches from apex_players order by name').fetchall()
    matches = db.execute('select kit_id, ranked, format, score from apex_matches order by id').fetchall()
    ratings = dict(db.execute("select (select name from apex_players p where p.uuid=r.uuid), elo from apex_ratings r where kit_id='sword'").fetchall())
    results.update(players=players, matches=matches, ratings=ratings)
    check('two_profiles', len(players) == 2, str(players))
    check('three_matches_recorded', len(matches) == 3 and [m[1] for m in matches] == [0, 0, 1], str(matches))
    check('stats_flushed', dict((p[0], p[3]) for p in players) == {'Alpha': 3, 'Bravo': 3}, str(players))
    check('elo_changed_once', ratings.get('Bravo', 0) > 1000 > ratings.get('Alpha', 9999) and ratings['Bravo'] - 1000 == 1000 - ratings['Alpha'], str(ratings))
    (RUN / 'verification.json').write_text(json.dumps(results, indent=1, default=str))
    print('ALL CHECKS PASSED', flush=True)


if __name__ == '__main__':
    main()
