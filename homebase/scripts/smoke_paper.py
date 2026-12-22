#!/usr/bin/env python3
"""Real Paper 1.21.11 smoke test for Homebase.

Downloads the latest Paper 1.21.11 build (SHA-256 checked), starts it twice with the plugin, runs the in-game
self-test (registry, every switch on/off, dialogs, bans, World Edit with the 30 ms budget, the bundled Null
Capital schematic, bots), turns all nine SMP modes on together, and checks the log for errors.
It does NOT test a real client clicking dialogs or real players fighting.
"""
import hashlib, json, os, queue, re, shutil, subprocess, sys, threading, time, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RUN = Path('/tmp/homebase-runtime'); RUN.mkdir(exist_ok=True)
JAR = next((ROOT / 'target').glob('Homebase-*.jar'))
MODES = ['strength', 'bliss', 'unstable', 'glitch', 'infuse', 'lifesteal', 'ranked', 'trim', 'level']

def get(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'ArenaHomebaseVerification/1.0 (CI testing)'})
    with urllib.request.urlopen(req, timeout=90) as r:
        return r.read()

builds = json.loads(get('https://fill.papermc.io/v3/projects/paper/versions/1.21.11/builds'))
if isinstance(builds, dict): builds = builds.get('builds', [])
build = max(builds, key=lambda x: x['id'])
download = build['downloads']['server:default']
data = get(download['url'])
expected = download.get('checksums', {}).get('sha256')
assert isinstance(expected, str) and len(expected) == 64, 'Paper API must provide SHA-256'
assert hashlib.sha256(data).hexdigest() == expected
(RUN / 'paper.jar').write_bytes(data)
(RUN / 'eula.txt').write_text('eula=true\n')
(RUN / 'server.properties').write_text('server-ip=127.0.0.1\nserver-port=25591\nonline-mode=false\nspawn-protection=0\nview-distance=3\nsimulation-distance=3\n'
    'level-type=minecraft:flat\ngenerate-structures=false\nmax-players=4\nallow-flight=true\nmotd=Disposable Homebase CI test\n')
(RUN / 'bukkit.yml').write_text('settings:\n  allow-end: false\n  update-folder: update\nspawn-limits:\n  monsters: 0\n  animals: 0\n')
plugins = RUN / 'plugins'; plugins.mkdir(exist_ok=True)
shutil.copy2(JAR, plugins / 'Homebase.jar')

results = {}

def launch(name, script):
    p = subprocess.Popen(['java', '-Xms1G', '-Xmx2G', '-Dcom.mojang.eula.agree=true', '-jar', 'paper.jar', '--nogui'], cwd=RUN,
                         stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
    lines = []; q = queue.Queue()
    def reader():
        for line in p.stdout:
            lines.append(line); q.put(line); print(line, end='', flush=True)
    threading.Thread(target=reader, daemon=True).start()
    def wait(pattern, seconds=240):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            if p.poll() is not None: raise RuntimeError('Server exited early: ' + str(p.returncode))
            try: line = q.get(timeout=1)
            except queue.Empty: continue
            m = re.search(pattern, line)
            if m: return m
        raise RuntimeError('Timed out waiting for ' + pattern)
    def cmd(text):
        p.stdin.write(text + '\n'); p.stdin.flush()
    try:
        wait(r'Done \(', 300)
        script(cmd, wait)
        cmd('stop'); p.wait(timeout=120)
        assert p.returncode == 0, 'exit code ' + str(p.returncode)
    finally:
        if p.poll() is None: p.kill(); p.wait()
    log = ''.join(lines)
    assert 'HOMEBASE_NATIVE_DIALOG_API_OK' in log, 'dialog API marker missing'
    for bad in ['Error occurred while enabling Homebase', 'Could not pass event', 'failed to start', 'failed to stop cleanly', 'tick failed', 'Edit failed', 'Command /', 'generated an exception']:
        hits = [l for l in lines if bad in l and ('Homebase' in l or 'dev.arena' in l or bad in ('Could not pass event', 'generated an exception'))]
        assert not hits, name + ': ' + bad + ' -> ' + ''.join(hits[:5])
    results[name] = {
        'selftest': [l.split('HOMEBASE_SELFTEST ', 1)[1].strip() for l in lines if 'HOMEBASE_SELFTEST ' in l],
        'status': [l.split('HOMEBASE_STATUS ', 1)[1].strip() for l in lines if 'HOMEBASE_STATUS ' in l],
    }
    return log

def first(cmd, wait):
    cmd('homebase status'); wait('HOMEBASE_STATUS')
    cmd('homebase selftest'); m = wait(r'HOMEBASE_SELFTEST_DONE pass=(\d+) fail=(\d+)', 600)
    results['first_pass'], results['first_fail'] = int(m.group(1)), int(m.group(2))
    assert int(m.group(2)) == 0, 'self-test failures'
    for mode in MODES:
        cmd('homebase toggle ' + mode + ' on'); wait(r'is now ON')
    for f in ['bots', 'bot_armies', 'broken_worlds']:
        cmd('homebase toggle ' + f + ' on'); wait(r'is now (ON|OFF)')
    cmd('homebase status'); m = wait(r'HOMEBASE_STATUS .*modes=\[([^\]]*)\]')
    modes = [x.strip() for x in m.group(1).split(',') if x.strip()]
    assert sorted(modes) == sorted(MODES), 'all nine modes stacked: ' + str(modes)
    cmd('homebase give'); wait(r'Items: .*unstable_strike_nuke')
    for w in ['null', 'warfront', 'kingdom', 'skylands']:
        cmd('homebase worlds create ' + w); wait(r'Ready: homebase_' + w, 240)
    cmd('bot list'); wait(r'bots .*AI ')
    time.sleep(5)

def second(cmd, wait):
    cmd('homebase status'); m = wait(r'HOMEBASE_STATUS .*modes=\[([^\]]*)\]')
    assert len([x for x in m.group(1).split(',') if x.strip()]) == 9, 'modes survive restart'
    cmd('homebase selftest quick'); m = wait(r'HOMEBASE_SELFTEST_DONE pass=(\d+) fail=(\d+)', 300)
    results['second_pass'], results['second_fail'] = int(m.group(1)), int(m.group(2))
    assert int(m.group(2)) == 0, 'quick self-test failures after restart'
    cmd('homebase rollback'); wait(r'#1 |No config snapshots')

launch('first_boot', first)
launch('restart', second)

import xml.etree.ElementTree as ET
suite = ET.parse(ROOT / 'target/surefire-reports/TEST-dev.arena.homebase.CoreTest.xml').getroot()
report = {
    'paper_version': '1.21.11', 'paper_build': build['id'], 'paper_sha256': hashlib.sha256(data).hexdigest(), 'java': 21,
    'plugin_jar': JAR.name, 'plugin_sha256': hashlib.sha256(JAR.read_bytes()).hexdigest(),
    'regression_tests': {k: int(suite.attrib[k]) for k in ['tests', 'failures', 'errors', 'skipped']},
    'runs': results,
    'all_nine_modes_stacked': True, 'restart_persists_modes': True,
    'client_dialog_clicks_tested': False, 'real_player_pvp_tested': False,
    'source_commit': os.environ.get('GITHUB_SHA', 'unknown'),
    'ci_run_url': 'https://github.com/' + os.environ.get('GITHUB_REPOSITORY', '') + '/actions/runs/' + os.environ.get('GITHUB_RUN_ID', ''),
}
(RUN / 'verification.json').write_text(json.dumps(report, indent=2) + '\n')
print('HOMEBASE_SMOKE_PASS ' + json.dumps({k: report[k] for k in ['paper_build', 'regression_tests']} | {'first': f"{results['first_pass']}/{results['first_pass'] + results['first_fail']}", 'second': f"{results['second_pass']}/{results['second_pass'] + results['second_fail']}"}), flush=True)
