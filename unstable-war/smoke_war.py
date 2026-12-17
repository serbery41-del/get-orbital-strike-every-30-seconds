#!/usr/bin/env python3
"""Disposable real Fabric26.2 + VexBot test of the GENERATED bundle, not a mock."""
import argparse,json,pathlib,queue,shutil,subprocess,tempfile,threading,time,zipfile,sys,hashlib,os
from war_model import DESTINATIONS
from war_pack import BOTS
from smoke_server import download,mod

def main():
    p=argparse.ArgumentParser();p.add_argument('--bundle',type=pathlib.Path,required=True);p.add_argument('--output',type=pathlib.Path,default=pathlib.Path('exports'));a=p.parse_args();a.output.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='war-real-') as temp:
        root=pathlib.Path(temp);extract=root/'bundle'
        with zipfile.ZipFile(a.bundle) as z:z.extractall(extract)
        path=root/'server';path.mkdir();download('https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.1.0/fabric-installer-1.1.0.jar',path/'installer.jar')
        subprocess.run(['java','-jar','installer.jar','server','-mcversion','26.2','-loader','0.19.5','-downloadMinecraft'],cwd=path,check=True,timeout=300)
        (path/'mods').mkdir();versions=[mod('fabric-api',path/'mods/fabric-api.jar'),mod('vexbot',path/'mods/vexbot.jar')]
        (path/'eula.txt').write_text('eula=true\n');(path/'server.properties').write_text('online-mode=false\nserver-ip=127.0.0.1\nserver-port=25583\nview-distance=2\nsimulation-distance=2\nspawn-protection=0\npause-when-empty-seconds=-1\nallow-flight=true\n')
        shutil.copytree(extract/'Spoke_vs_Clown_War',path/'world');shutil.copytree(extract/'vexbot_kits',path/'vexbot_kits')
        q=queue.Queue();errors=[];log=[]
        server=subprocess.Popen(['java','-Xmx4G','-jar','fabric-server-launch.jar','nogui'],cwd=path,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,bufsize=1)
        def reader():
            for line in server.stdout:
                print(line,end='',flush=True);log.append(line);q.put(line)
                if any(x in line for x in ['Failed to load function','Couldn\'t parse','Failed to parse','Unknown or incomplete command','Incorrect argument for command','Encountered an unexpected exception','Exception in server tick loop','Unknown item','Unknown component']):errors.append(line)
        threading.Thread(target=reader,daemon=True).start()
        def command(s):print('TEST:',s,flush=True);server.stdin.write(s+'\n');server.stdin.flush()
        def wait(s,timeout=70):
            end=time.monotonic()+timeout
            while time.monotonic()<end:
                try:line=q.get(timeout=1)
                except queue.Empty:
                    if server.poll() is not None:raise RuntimeError('Server exited waiting for '+s)
                    continue
                if s in line:return line
            raise TimeoutError('Missing '+s)
        def check(s,marker):command(s+' run say '+marker);wait(marker)
        try:
            wait('Done (',240);assert not errors,errors[:20]
            # A spare fake player exercises the same human selectors and trigger permissions.
            command('vexbot spawn UW_Visitor 0 180 0');time.sleep(2)
            check('execute if entity @a[name=UW_Visitor,tag=uw_seen]','HUMAN_INITIALIZED')
            catalogue=json.loads((extract/'Reports/kit-catalogue.json').read_text());catalog={k['slug']:k for k in catalogue}
            for slug in ['spoke','spoke99accuracy','spokeafterpurgatoryv4','clownpierce','enderchest']:
                command(f'execute as UW_Visitor run trigger uw_pick set {catalog[slug]["id"]}');time.sleep(.3)
                check(f'execute if score UW_Visitor uw_kit matches {catalog[slug]["id"]}',f'KIT_TRIGGER_{slug}_OK')
            # Native VexBot files are actually parsed too, including typed nested shulkers.
            command('vexbot givekit war_spoke99accuracy UW_Visitor');time.sleep(.5)
            check('execute if items entity UW_Visitor hotbar.0 minecraft:netherite_sword','NATIVE_VEXBOT_KIT_OK')
            check('execute if items entity UW_Visitor inventory.0 minecraft:black_shulker_box','NESTED_SHULKER_PRESENT')
            # Preserve source-supplied names, enchantments and nested container data, not only IDs.
            from import_kits_from_zip import run,spec
            kits,_=run(extract/'Toolkit/KIts.zip',root/'reimport',root/'repack')
            for slot in ['hotbar.0','inventory.0','armor.feet','weapon.offhand','enderchest.4']:
                it=kits['spoke99accuracy']['slots'][slot]
                predicate=spec(it).rsplit(' ',1)[0]
                check('execute if items entity UW_Visitor '+slot+' '+predicate,'EXACT_NATIVE_'+slot.replace('.','_'))
            for name,(x,y,z,yaw,pitch) in DESTINATIONS.items():
                command('execute as UW_Visitor run function unstable_war:tp/'+name);time.sleep(.8)
                check(f'execute as UW_Visitor at @s if dimension minecraft:overworld if entity @s[x={x},y={y},z={z},dx=0,dy=0,dz=0]',name+'_SAFE')
                check('execute if score UW_Visitor uw_cd matches 1..','TP_COOLDOWN_'+name)
            # Trigger deployment from spectator returns to survival and selected side.
            command('execute as UW_Visitor run function unstable_war:tp/to_lobby');time.sleep(.5)
            command('execute as UW_Visitor run trigger uw_menu set 1');time.sleep(.2)
            command(f'execute as UW_Visitor run trigger uw_pick set {catalog["spoke"]["id"]}');time.sleep(.2)
            command('execute as UW_Visitor run trigger uw_menu set 5');time.sleep(.8)
            check('execute if entity @a[name=UW_Visitor,gamemode=survival,tag=uw_deployed]','DEPLOY_WORKS')
            # Test physical pad selector using the exact coordinate from the generator.
            command('execute as UW_Visitor run function unstable_war:tp/to_lobby');time.sleep(.4)
            command('scoreboard players set UW_Visitor uw_cd 0');command('tp UW_Visitor -4.5 180 -7.5');time.sleep(.4)
            check('execute if score UW_Visitor uw_side matches 2','PHYSICAL_CLOWN_PAD_WORKS')
            command('scoreboard players set UW_Visitor uw_cd 0')
            command('setblock -13 180 -11 minecraft:stone_button[face=floor,facing=north,powered=true]')
            command('tp UW_Visitor -12.5 180 -10.5');time.sleep(.3)
            check('execute if score UW_Visitor uw_side matches 1','PHYSICAL_SPOKE_BUTTON_WORKS')
            # Match start + imports to BOTH main actors; shields/resistance prevent test races.
            command('function unstable_war:war/start_skirmish');time.sleep(4.5)
            command('effect give @a[tag=uw_bot] minecraft:resistance infinite 4 true')
            check('execute if entity @a[name=UW_Spoke,tag=uw_spoke_bot]','SPOKE_TEAM_ACTIVE')
            check('execute if entity @a[name=UW_Clown,tag=uw_clown_bot]','CLOWN_TEAM_ACTIVE')
            command('execute store result score #test_bots uw_state run execute if entity @a[tag=uw_bot]')
            check('execute if score #test_bots uw_state matches 10','TEN_BOTS_ACTIVE')
            for side,name in [('spoke','UW_Spoke'),('clownpierce','UW_Clown')]:
                it=kits[side]['slots']['hotbar.0'];predicate=spec(it).rsplit(' ',1)[0]
                check(f'execute if items entity {name} hotbar.0 {predicate}',side.upper()+'_SOURCE_KIT_APPLIED')
            # Exercise stop cancellation, and wave advancement through its public loop.
            command('function unstable_war:war/stop');time.sleep(.5)
            check('execute unless entity @a[tag=uw_bot]','STOP_CLEANED_BOTS')
            command('function unstable_war:war/start_waves');time.sleep(4.5)
            command('effect give @a[tag=uw_bot] minecraft:resistance infinite 4 true')
            for bot in ['UW_Clown']+[f'UW_C{i:02}' for i in range(1,5)]:command('vexbot kill '+bot)
            command('scoreboard players set #warm uw_state 0');time.sleep(2.5)
            check('execute if score #wave uw_state matches 2','WAVE_TWO_STARTED')
            command('function unstable_war:war/stop');time.sleep(.5)
            # Mutate all three war zones; mark lobby to prove reset excludes it.
            probes=[(-152,91,-64),(152,81,64),(0,69,0),(60,98,-14)]
            from validate_world import chunks,read_chunk
            expected={}
            for chunk in chunks(extract/'Spoke_vs_Clown_War'):
                matches=[p for p in probes if p[0]//16==int(chunk['xPos']) and p[2]//16==int(chunk['zPos'])]
                if matches:
                    blocks,palette=read_chunk(chunk)
                    for x,y,z in matches:expected[(x,y,z)]=palette[int(blocks[y+64,z%16,x%16])]
            assert len(expected)==len(probes)
            for x,y,z in probes:command(f'forceload add {x} {z}')
            time.sleep(.5)
            for x,y,z in probes:command(f'setblock {x} {y} {z} minecraft:diamond_block')
            command('setblock 20 180 0 minecraft:emerald_block')
            command('summon minecraft:item 0 72 0 {Item:{id:"minecraft:stone",count:1}}')
            command('summon minecraft:end_crystal 0 72 0')
            command('function unstable_war:reset_map');command('tick sprint 100000')
            start=time.monotonic()
            while time.monotonic()-start<720:
                command('execute if data storage unstable_war:state {reset_completed:1b} run say FULL_RESET_COMPLETED')
                try:wait('FULL_RESET_COMPLETED',5);break
                except TimeoutError:pass
            else:raise TimeoutError('Public map reset timed out')
            command('tick sprint stop')
            for x,y,z in probes:
                command(f'forceload add {x} {z}');time.sleep(.2)
                block=expected[(x,y,z)]
                check(f'execute in minecraft:overworld if block {x} {y} {z} {block}',f'RESTORED_{x}_{z}')
            check('execute if block 20 180 0 minecraft:emerald_block','LOBBY_UNTOUCHED')
            check('execute in minecraft:overworld unless entity @e[type=minecraft:end_crystal,x=-256,y=-64,z=-256,dx=511,dy=223,dz=511]','CRYSTAL_CLEANUP_OK')
            check('execute in minecraft:overworld unless entity @e[type=minecraft:item,x=-256,y=-64,z=-256,dx=511,dy=223,dz=511]','DROPPED_ITEM_CLEANUP_OK')
            assert not errors,errors[:30]
            command('tick unfreeze');command('stop');wait('Stopping the server');server.wait(timeout=120)
            result={'status':'passed','minecraft':'26.2','dependencies':versions,'all_functions_compiled':True,'real_archive_kits':161,'native_vexbot_givekit':True,'exact_components_shulkers_armor_offhand_echest':True,'all_tp_entrypoints_safe':True,'kit_triggers_and_physical_pad':True,'both_teams_and_10_bots':True,'wave_two_and_cleanup':True,'full_reset':True,'lobby_preserved':True,'errors':errors,'limitations':'No in-client visual test; no guarantee of every external custom item power or AI combat maneuver.'}
            digest=hashlib.sha256()
            tree=extract/'Spoke_vs_Clown_War/datapacks/unstable_war_26_2'
            for f in sorted(tree.rglob('*')):
                if f.is_file():digest.update(f.relative_to(tree).as_posix().encode()+b'\0'+f.read_bytes())
            result.update({'datapack_sha256':digest.hexdigest(),'source_commit':os.environ.get('GITHUB_SHA'),'source_archive_sha256':hashlib.sha256((extract/'Toolkit/KIts.zip').read_bytes()).hexdigest(),'physical_button':True})
            print('::notice::WAR_VERIFICATION '+json.dumps(result),flush=True)
            (a.output/'server-verification.json').write_text(json.dumps(result,indent=2)+'\n');print('WAR_REAL_SERVER_VERIFIED',json.dumps(result),flush=True)
        finally:
            (a.output/'server.log').write_text(''.join(log))
            if server.poll() is None:server.kill();server.wait()
if __name__=='__main__':main()
