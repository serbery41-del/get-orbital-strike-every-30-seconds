#!/usr/bin/env python3
"""Real Paper smoke test WITHOUT the private prerequisite; never creates a dummy.
Tests startup, fail-closed command handling, directories, and a clean restart.
Does not claim successful placements, NPC combat, or client GUI tests.
"""
import hashlib,json,os,queue,shutil,subprocess,threading,time,urllib.request
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1];RUN=Path('/tmp/homebase-runtime');RUN.mkdir(exist_ok=True)
def get(url):
    req=urllib.request.Request(url,headers={'User-Agent':'ArenaHomebaseVerification/0.1 (CI testing)'})
    with urllib.request.urlopen(req,timeout=90) as r:return r.read()
builds=json.loads(get('https://fill.papermc.io/v3/projects/paper/versions/1.21.11/builds'))
if isinstance(builds,dict):builds=builds.get('builds',[])
build=max(builds,key=lambda x:x['id']);download=build['downloads']['server:default'];data=get(download['url'])
expected=download.get('checksums',{}).get('sha256')
assert isinstance(expected,str) and len(expected)==64, 'Paper API must provide SHA-256'
assert hashlib.sha256(data).hexdigest()==expected
(RUN/'paper.jar').write_bytes(data)
(RUN/'eula.txt').write_text('eula=true\n')
(RUN/'server.properties').write_text('server-ip=127.0.0.1\nserver-port=25591\nonline-mode=false\nspawn-protection=0\nview-distance=2\nsimulation-distance=2\nlevel-type=minecraft:flat\ngenerate-structures=false\nmax-players=2\nmotd=Disposable Homebase CI test\n')
(RUN/'bukkit.yml').write_text('settings:\n  allow-end: false\n  update-folder: update\nspawn-limits:\n  monsters: 0\n  animals: 0\n')
plugins=RUN/'plugins';plugins.mkdir(exist_ok=True)
shutil.copy2(ROOT/'target/homebase-0.2.0.jar',plugins/'Homebase.jar')
assert not (plugins/'Homebase/maps/all maps in one.zip').exists()
def launch(restart=False):
    p=subprocess.Popen(['java','-Xms512M','-Xmx1536M','-Dcom.mojang.eula.agree=true','-jar','paper.jar','--nogui'],cwd=RUN,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,bufsize=1)
    lines=[];q=queue.Queue()
    def reader():
        for line in p.stdout:lines.append(line);q.put(line);print(line,end='',flush=True)
    threading.Thread(target=reader,daemon=True).start()
    def wait(text,seconds=240):
        deadline=time.monotonic()+seconds
        while time.monotonic()<deadline:
            if p.poll() is not None:raise RuntimeError('Server exited early: '+str(p.returncode))
            try:line=q.get(timeout=1)
            except queue.Empty:continue
            if text in line:return
        raise RuntimeError('Timed out waiting for '+text)
    def cmd(text):p.stdin.write(text+'\n');p.stdin.flush()
    try:
        wait('Done (',300);cmd('homebase status');wait('Packages=0; instances=0;')
        cmd('homebase maps refresh');wait('Required external map archive is missing or empty.')
        cmd('homebase cancel');wait('Required external map archive is missing or empty.')
        cmd('stop');p.wait(timeout=90)
        assert p.returncode==0
        log=''.join(lines)
        assert 'LOCKED:' in log
        assert 'HOMEBASE_NATIVE_DIALOG_API_OK' in log
        assert 'Error occurred while enabling Homebase' not in log
        assert 'Unhandled exception' not in log
        assert not list((plugins/'Homebase/instances').glob('*/instance.yml'))
        assert not (plugins/'Homebase/maps/all maps in one.zip').exists()
    finally:
        if p.poll() is None:p.kill();p.wait()
launch();launch(True)
report={'paper_version':'1.21.11','paper_build':build['id'],'paper_sha256':hashlib.sha256(data).hexdigest(),'java':21,'startup':True,'missing_prerequisite_blocks_commands':True,'clean_restart_no_instances':True,'real_required_archive_downloaded_or_opened':False,'placeholder_archive_created':False,'placement_runtime_tested':False,'citizens_runtime_tested':False,'client_gui_tested':False,'native_dialog_api_constructed':True,'pearl_cannon_gameplay_tested':False}
report.update(source_commit=os.environ.get('GITHUB_SHA','unknown'),ci_run_url='https://github.com/'+os.environ.get('GITHUB_REPOSITORY','')+'/actions/runs/'+os.environ.get('GITHUB_RUN_ID',''),plugin_sha256=hashlib.sha256((ROOT/'target/homebase-0.2.0.jar').read_bytes()).hexdigest())
import xml.etree.ElementTree as ET
suite=ET.parse(ROOT/'target/surefire-reports/TEST-dev.arena.homebase.CoreTest.xml').getroot()
report['regression_tests']={key:int(suite.attrib[key]) for key in ['tests','failures','errors','skipped']}
(RUN/'verification.json').write_text(json.dumps(report,indent=2)+'\n');print('HOMEBASE_SMOKE_PASS '+json.dumps(report),flush=True)
