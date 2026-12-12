#!/usr/bin/env python3
"""Real Fabric 26.2 + separately downloaded VexBot integration and full-reset smoke test.
Requires Java 25, outbound Mojang/Fabric/Modrinth access. Does not redistribute dependencies.
"""
import argparse,json,pathlib,queue,shutil,socket,subprocess,tempfile,threading,time,urllib.request,re
ROOT=pathlib.Path(__file__).resolve().parent

def download(url,path):
    req=urllib.request.Request(url,headers={'User-Agent':'UnstableMap-IntegrationTest/1.0'})
    with urllib.request.urlopen(req,timeout=120) as r,open(path,'wb') as f:shutil.copyfileobj(r,f)
def json_url(url):
    req=urllib.request.Request(url,headers={'User-Agent':'UnstableMap-IntegrationTest/1.0'})
    with urllib.request.urlopen(req,timeout=90) as r:return json.load(r)
def mod(project,path):
    url='https://api.modrinth.com/v2/project/'+project+'/version?game_versions=%5B%2226.2%22%5D&loaders=%5B%22fabric%22%5D'
    versions=json_url(url);version=next(v for v in versions if v['version_type']=='release')
    file=next(f for f in version['files'] if f.get('primary'))
    download(file['url'],path);return {'project':project,'version':version['version_number'],'filename':file['filename']}
def main():
    p=argparse.ArgumentParser();p.add_argument('--output',type=pathlib.Path,default=ROOT);p.add_argument('--skip-reset',action='store_true');p.add_argument('--dump-template',action='store_true');a=p.parse_args()
    with tempfile.TemporaryDirectory(prefix='unstable-smoke-') as temp:
        path=pathlib.Path(temp);download('https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.1.0/fabric-installer-1.1.0.jar',path/'installer.jar')
        subprocess.run(['java','-jar','installer.jar','server','-mcversion','26.2','-loader','0.19.5','-downloadMinecraft'],cwd=path,check=True,timeout=300)
        (path/'eula.txt').write_text('eula=true\n');(path/'mods').mkdir()
        versions=[mod('fabric-api',path/'mods/fabric-api.jar'),mod('vexbot',path/'mods/vexbot.jar')]
        (path/'server.properties').write_text('online-mode=false\nserver-ip=127.0.0.1\nserver-port=25583\nview-distance=2\nsimulation-distance=2\nspawn-protection=0\npause-when-empty-seconds=-1\nallow-flight=true\n')
        if not a.dump_template:shutil.copytree(a.output/'saves/Unstable_SMP_Simulator',path/'world')
        q=queue.Queue();lines=[];errors=[]
        server=subprocess.Popen(['java','-Xmx3G','-jar','fabric-server-launch.jar','nogui'],cwd=path,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,bufsize=1)
        def read():
            for line in server.stdout:
                print(line,end='',flush=True);lines.append(line);q.put(line)
                if any(s in line for s in ['Failed to load function','Couldn\'t parse','Failed to parse','Unknown or incomplete command','Incorrect argument for command','Exception in server tick loop','Encountered an unexpected exception']):errors.append(line)
        threading.Thread(target=read,daemon=True).start()
        def wait(text,timeout=120):
            end=time.monotonic()+timeout
            while time.monotonic()<end:
                try:line=q.get(timeout=1)
                except queue.Empty:
                    if server.poll() is not None:raise RuntimeError('Server exited waiting for '+text)
                    continue
                if text in line:return line
            raise TimeoutError('Missing '+text)
        def command(s):
            print('TEST:',s,flush=True);server.stdin.write(s+'\n');server.stdin.flush()
        def check(cmd,marker):command(cmd+' run say '+marker);wait(marker)
        try:
            wait('Done (',240)
            if a.dump_template:
                command('stop');wait('Stopping the server');server.wait(timeout=120)
                import nbtlib
                print('WORLD_PATHS',json.dumps([str(p.relative_to(path/'world')) for p in (path/'world').rglob('*') if p.is_file()][:60]),flush=True)
                for file in ['level.dat','data/minecraft/world_gen_settings.dat','dimensions/minecraft/overworld/data/minecraft/dimension_data.dat']:
                    f=path/'world'/file
                    if f.exists():print('WORLD_TEMPLATE',file,nbtlib.load(f).snbt(),flush=True)
                raise RuntimeError('Template inspection complete; use this actual 26.2 schema')
            # Compilation of all 13k functions catches unsupported components and VexBot aliases.
            assert not errors,errors[:20]
            for x,y,z,block in [(0,174,0,'glass'),(100,86,0,'obsidian'),(28,74,10,'sticky_piston'),(-12,45,16,'chest'),(176,67,-15,'beacon'),(-195,75,-110,'packed_ice'),(0,44,173,'netherrack')]:
                command(f'forceload add {x} {z}');time.sleep(.3)
                check(f'execute if block {x} {y} {z} minecraft:{block}',f'LANDMARK_{x}_{y}_{z}_OK')
                command(f'forceload remove {x} {z}')
            command('function unstable_sim:scenario/duel');time.sleep(3);command('tick freeze')
            check('execute if entity @a[name=US_Wemmbu]','WEMMBU_SPAWNED')
            check('execute if entity @a[name=US_Flame]','FLAME_SPAWNED')
            check('execute if items entity US_Wemmbu hotbar.0 minecraft:mace','WEMMBU_KIT_OK')
            check('execute if items entity US_Flame hotbar.1 minecraft:obsidian','FLAME_KIT_OK')
            command('tick unfreeze');command('function unstable_sim:scenario/waves');time.sleep(11);command('tick freeze')
            command('execute store result score #law_count us_sim run execute if entity @a[tag=us_law]')
            command('scoreboard players get #law_count us_sim');count=wait('#law_count has ')
            number=int(re.search(r'has (\d+)',count).group(1));assert 30<=number<=40,count
            command('function unstable_sim:scenario/stop');command('tick unfreeze');time.sleep(2)
            if not a.skip_reset:
                # Change blocks in all zones and empty a crypt chest, then run the PUBLIC entry point.
                probes=[(0,174,0,'glass'),(100,86,0,'obsidian'),(28,74,10,'sticky_piston'),(-12,45,16,'chest'),(176,67,-15,'beacon'),(-195,75,-110,'packed_ice'),(0,44,173,'netherrack')]
                for x,y,z,block in probes:command(f'forceload add {x} {z}')
                time.sleep(1)
                for x,y,z,block in probes:command(f'setblock {x} {y} {z} minecraft:diamond_block')
                for x,y,z,block in probes:command(f'forceload remove {x} {z}')
                command('function unstable_sim:rebuild_all');command('tick sprint 100000')
                start=time.monotonic()
                while time.monotonic()-start<720:
                    command('execute if data storage unstable_sim:state {reset_completed:1b} run say FULL_RESET_COMPLETED')
                    try:wait('FULL_RESET_COMPLETED',5);break
                    except TimeoutError:pass
                else:raise TimeoutError('Full reset did not complete in twelve minutes')
                command('tick sprint stop')
                for x,y,z,block in probes:
                    command(f'forceload add {x} {z}');time.sleep(.2)
                    check(f'execute if block {x} {y} {z} minecraft:{block}',f'RESET_{x}_{y}_{z}_OK');command(f'forceload remove {x} {z}')
                command('forceload add -12 16');time.sleep(.3)
                command('data get block -12 45 16 Items');wait('minecraft:totem_of_undying')
            assert not errors,errors[:20]
            command('stop');wait('Stopping the server');server.wait(timeout=120)
            result={'minecraft':'26.2','java':'25','dependencies':versions,'landmarks':True,'duel_spawns_and_kits':True,'law_wave_count_observed':number,'full_public_reset':not a.skip_reset,'parser_errors':errors,'note':'Exercises real VexBot command loading, spawning, equipment and squads. Does not prove every requested combat combo succeeds.'}
            (a.output/'exports/server-verification.json').write_text(json.dumps(result,indent=2)+'\n');print('REAL_SERVER_VERIFIED',json.dumps(result),flush=True)
        finally:
            if server.poll() is None:server.kill();server.wait()
if __name__=='__main__':main()
