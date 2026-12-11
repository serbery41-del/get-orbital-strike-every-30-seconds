#!/usr/bin/env python3
"""Disposable real 1.21.11 server + two unmodded protocol clients. No mock world APIs."""
import pathlib, tempfile, subprocess, urllib.request, shutil, socket, threading, queue, time, json, re
ROOT=pathlib.Path(__file__).resolve().parents[1]
def download(url,path):
    with urllib.request.urlopen(url,timeout=90) as r,open(path,'wb') as f: shutil.copyfileobj(r,f)
def main():
    with tempfile.TemporaryDirectory(prefix='voidfarlands-') as d:
        path=pathlib.Path(d)
        download('https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.0.2/fabric-installer-1.0.2.jar',path/'installer.jar')
        subprocess.run(['java','-jar','installer.jar','server','-mcversion','1.21.11','-loader','0.19.5','-downloadMinecraft'],cwd=path,check=True,timeout=240)
        (path/'eula.txt').write_text('eula=true\n')
        with socket.socket() as s: s.bind(('127.0.0.1',0)); port=s.getsockname()[1]
        (path/'server.properties').write_text(f'online-mode=false\nserver-ip=127.0.0.1\nserver-port={port}\nview-distance=2\nsimulation-distance=2\nspawn-protection=0\nallow-flight=true\npause-when-empty-seconds=-1\n')
        (path/'mods').mkdir(); (path/'config').mkdir()
        # Supported config, not a privileged test-only gameplay path. Guaranteed candidate per chunk.
        (path/'config/voidfarlands.json').write_text(json.dumps({'requireUnstableGeneration':True,'unstableGenerationEnabled':True,'structureChance':1,'anomaliesEnabled':False,'realitySurgeChance':1}))
        shutil.copy2(ROOT/'build/libs/void-farlands-1.2.1+1.21.11.jar',path/'mods')
        download('https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.139.4+1.21.11/fabric-api-0.139.4+1.21.11.jar',path/'mods/fabric-api.jar')
        processes=[]
        def launch(args):
            p=subprocess.Popen(args,cwd=path,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,bufsize=1)
            processes.append(p); q=queue.Queue()
            def collect():
                for line in p.stdout: print(line,end='',flush=True); q.put(line)
            threading.Thread(target=collect,daemon=True).start()
            return p,q
        def expect(q,text,timeout=90):
            end=time.monotonic()+timeout
            while time.monotonic()<end:
                try: line=q.get(timeout=1)
                except queue.Empty:
                    if server.poll() is not None: raise RuntimeError('Server exited waiting for '+text)
                    continue
                if text in line: return line
                if any(error in line for error in ('Couldn\'t parse', 'Failed to parse','That position is not loaded','Failed to place','Unknown or incomplete command','Incorrect argument')): raise AssertionError(line)
            raise TimeoutError('Missing output: '+text)
        server,q=launch(['java','-Dvoidfarlands.diagnostics=true','-Xmx2G','-jar','fabric-server-launch.jar','nogui'])
        def cmd(s,text):
            print('TEST COMMAND:',s,flush=True); server.stdin.write(s+'\n'); server.stdin.flush(); return expect(q,text)
        try:
            expect(q,'Done (',180)
            bot,bq=launch(['node',str(ROOT/'scripts/vanilla_client.cjs'),str(port),'VoidTester'])
            expect(bq,'VANILLA_CLIENT_READY')
            helper,hq=launch(['node',str(ROOT/'scripts/vanilla_client.cjs'),str(port),'VoidObserver'])
            expect(hq,'VANILLA_CLIENT_READY')
            cmd('gamemode creative VoidTester','Set VoidTester')
            cmd('effect give VoidTester minecraft:invisibility 60 0 true','Applied effect')
            time.sleep(1)
            helper.stdin.write('tab-check\n'); helper.stdin.flush()
            expect(hq,'VANILLA_TAB_CHECK 2 1',10)
            cmd('effect clear VoidTester','Removed')
            time.sleep(0.5); helper.stdin.write('tab-check\n'); helper.stdin.flush(); expect(hq,'VANILLA_TAB_CHECK 2 2',10)
            cmd('execute in minecraft:the_nether run forceload add 12500000 0','Marked')
            time.sleep(3)
            cmd('execute in minecraft:the_nether if block 12500004 128 4 minecraft:air run say ROOF_DISABLED_OK','ROOF_DISABLED_OK')
            cmd('gamerule voidfarlands:unstable_generation true','true')
            cmd('execute in minecraft:the_nether run forceload add 12500256 0','Marked')
            time.sleep(4)
            cmd('execute in minecraft:the_nether if block 12500260 128 4 minecraft:obsidian run say ROOF_ENABLED_OK','ROOF_ENABLED_OK')
            cmd('execute in minecraft:the_nether run forceload add -12500256 0','Marked')
            time.sleep(4)
            cmd('execute in minecraft:the_nether if block -12500252 128 4 minecraft:obsidian run say NEGATIVE_ROOF_OK','NEGATIVE_ROOF_OK')
            cmd('gamerule voidfarlands:unstable_generation false','false')
            cmd('execute in minecraft:the_nether run forceload add 12500512 0','Marked')
            time.sleep(3)
            cmd('execute in minecraft:the_nether if block 12500516 128 4 minecraft:air run say ROOF_DISABLED_AGAIN_OK','ROOF_DISABLED_AGAIN_OK')
            cmd('execute in voidfarlands:under_end run forceload add 0 0','Marked')
            cmd('execute in voidfarlands:under_end run forceload add 48 48 288 96','Marked')
            time.sleep(2)
            for i,name in enumerate(['void_sanctum','ruined_bridge','suspended_monolith','loot_vault']):
                cmd(f'execute in voidfarlands:under_end run place template voidfarlands:{name} 0 {40+i*25} 0','Loaded template')
                cmd(f'execute in voidfarlands:under_end run place structure voidfarlands:{name} {64+i*64} 80 64','Generated structure')
            cmd('loot give VoidTester loot voidfarlands:chests/farlands','Dropped')
            cmd('loot give VoidTester loot voidfarlands:chests/void_vault','Dropped')
            cmd('execute in minecraft:the_end run tp VoidTester 0 90 0','Teleported VoidTester')
            time.sleep(1) # Complete the vanilla dimension-change immunity/ack before simulating a fall.
            cmd('gamemode survival VoidTester','Set VoidTester')
            cmd('execute in minecraft:the_end run tp VoidTester 0 -1 0','Teleported VoidTester')
            elapsed=[]
            for tick in (1,2):
                hit=expect(q,f'END_VOID_TICK VoidTester tick={tick} accepted=true')
                values=re.search(r'healthBefore=([\d.]+) healthAfter=([\d.]+)',hit)
                assert values and abs(float(values.group(1))-float(values.group(2))-4.0)<0.01,hit
                elapsed.append(int(re.search(r'elapsedTicks=(\d+)',hit).group(1)))
            assert elapsed[1]-elapsed[0]==20,elapsed
            expect(q,'UNDER_END_TRANSITION VoidTester after 2 spaced void hits')
            time.sleep(0.5)
            cmd('execute as VoidTester at @s if dimension voidfarlands:under_end run say TRANSITION_OK','TRANSITION_OK')
            position=cmd('data get entity VoidTester Pos','has the following entity data')
            assert re.search(r'180\.0+d',position),position
            health=cmd('data get entity VoidTester Health','has the following entity data')
            match=re.search(r'data: ([\d.]+)f',health); assert match and 0<float(match.group(1))<=20,health
            cmd('execute in voidfarlands:under_end if block 0 179 0 minecraft:end_stone run say PLATFORM_OK','PLATFORM_OK')
            time.sleep(4)
            assert bot.poll() is None and helper.poll() is None,'Vanilla client disconnected'
            # Destination is deliberately outside every preloaded region: exercise real async generation.
            cmd('gamemode creative VoidTester','Set VoidTester')
            cmd('execute in minecraft:the_end run tp VoidTester 8192 90 8192','Teleported VoidTester')
            cmd('effect give VoidTester minecraft:instant_health 1 10 true','Applied effect')
            time.sleep(1.5)
            cmd('gamemode survival VoidTester','Set VoidTester')
            cmd('execute in minecraft:the_end run tp VoidTester 8192 -1 8192','Teleported VoidTester')
            for tick in (1,2):
                expect(q,f'END_VOID_TICK VoidTester tick={tick} accepted=true')
            expect(q,'UNDER_END_DESTINATION cold=true')
            expect(q,'UNDER_END_TRANSITION VoidTester after 2 spaced void hits')
            cmd('execute as VoidTester at @s if dimension voidfarlands:under_end run say COLD_ARRIVAL_OK','COLD_ARRIVAL_OK')
            cmd('execute in voidfarlands:under_end if block 8192 179 8192 minecraft:end_stone run say COLD_PLATFORM_OK','COLD_PLATFORM_OK')
            # Use a real vanilla use-item packet to throw an owned pearl through cleared void.
            cmd('gamemode creative VoidTester','Set VoidTester')
            cmd('execute in voidfarlands:under_end run forceload add 8300 8300','Marked')
            time.sleep(1)
            server.stdin.write('execute in voidfarlands:under_end run fill 8300 0 8300 8300 15 8300 air\n');server.stdin.flush()
            cmd('execute in voidfarlands:under_end run tp VoidTester 8300.5 4 8300.5 0 90','Teleported VoidTester')
            expect(bq,'VANILLA_TELEPORT_CONFIRMED 8300.5 4 8300.5')
            cmd('item replace entity VoidTester weapon.mainhand with minecraft:ender_pearl 2','Replaced')
            bot.stdin.write('pearl\n');bot.stdin.flush()
            expect(q,'PEARL_RETURN VoidTester to normal End platform')
            cmd('execute as VoidTester at @s if dimension minecraft:the_end run say PEARL_DIMENSION_OK','PEARL_DIMENSION_OK')
            cmd('execute in minecraft:the_end if block 100 48 0 minecraft:obsidian run say PEARL_PLATFORM_OK','PEARL_PLATFORM_OK')
            # Discover actual native worldgen, not only manual /place command geometry.
            located=cmd('execute in voidfarlands:under_end run locate structure voidfarlands:void_sanctum','is at [')
            coordinates=re.search(r'\[(-?\d+), ~, (-?\d+)\]',located);assert coordinates,located
            rx,rz=map(int,coordinates.groups())
            cmd(f'execute in voidfarlands:under_end run tp VoidTester {rx+8} 90 {rz+8}','Teleported VoidTester')
            expect(q,'RUIN_DEFENDERS count=3 surge=true')
            cmd('item replace entity VoidTester weapon.mainhand with minecraft:compass','Replaced')
            time.sleep(0.5);bot.stdin.write('use\n');bot.stdin.flush()
            expect(q,'RUIN_COMPASS ')
            for name in ['farlands_monolith','farlands_spire','void_sanctum','ruined_bridge','suspended_monolith','loot_vault','cartographer_cache','reality_surge']:
                cmd('loot give VoidTester loot voidfarlands:chests/'+name,'Dropped')
            cmd(f'execute in voidfarlands:under_end positioned {rx+8} 90 {rz+8} as @e[tag=voidfarlands_guard,distance=..80] run damage @s 100 minecraft:player_attack by VoidTester','Applied')
            expect(q,'REALITY_SURGE_REWARD ')
            # Fixed capital is native chunk worldgen, not a /place or one-shot runtime paste.
            cmd('execute in voidfarlands:under_end run forceload add 19984 299504 20015 299535','Marked')
            def wait_capital_loaded(x,y,z):
                deadline=time.monotonic()+90
                while time.monotonic()<deadline:
                    server.stdin.write(f'execute in voidfarlands:under_end if loaded {x} {y} {z} run say CAPITAL_READY\n');server.stdin.flush()
                    try: expect(q,'CAPITAL_READY',1);return
                    except TimeoutError: pass
                raise TimeoutError('Capital chunk never reached FULL')
            # Worker logs may precede the forceload command's confirmation. Test actual readiness.
            wait_capital_loaded(19997,40,299519)
            cmd('execute in voidfarlands:under_end if block 19997 39 299515 minecraft:purpur_block run say CAPITAL_FLOOR_OK','CAPITAL_FLOOR_OK')
            cmd('execute in voidfarlands:under_end if block 19997 40 299519 minecraft:chest run say CAPITAL_CHEST_OK','CAPITAL_CHEST_OK')
            cmd('execute in voidfarlands:under_end run data get block 19997 40 299519 LootTable','voidfarlands:chests/capital_pvp')
            cmd('loot give VoidTester loot voidfarlands:chests/capital_pvp','Dropped')
            cmd('execute in voidfarlands:under_end run tp VoidTester 19997 41 299515','Teleported VoidTester')
            expect(q,'capital:19997:299515')
            # Runtime /place cannot duplicate it in another location or refill an existing chest.
            cmd('execute in voidfarlands:under_end run setblock 19997 40 299519 minecraft:amethyst_block','Changed')
            # A real original tower above the old dimension ceiling must survive the full-height import.
            manifest=json.loads((ROOT/'src/main/resources/assets/voidfarlands/capital/manifest.json').read_text())
            hx,hy,hz,block=manifest['height_probe']
            cmd(f'execute in voidfarlands:under_end run forceload add {hx} {hz}','Marked')
            wait_capital_loaded(hx,hy,hz)
            cmd(f'execute in voidfarlands:under_end if block {hx} {hy} {hz} {block} run say CAPITAL_HEIGHT_OK','CAPITAL_HEIGHT_OK')
            cmd('execute in voidfarlands:under_end run forceload add 20069 299855','Marked')
            wait_capital_loaded(20069,142,299855)
            cmd('execute in voidfarlands:under_end if block 20069 142 299855 minecraft:hopper run say CAPITAL_REDSTONE_OK','CAPITAL_REDSTONE_OK')
            cmd('execute in voidfarlands:under_end run data get block 20069 142 299855 id','minecraft:hopper')
            bot.stdin.write('mod-chat-check\n');bot.stdin.flush()
            expect(bq,'VANILLA_MOD_CHAT_CHECK 0')
            cmd('stop','Stopping the server'); server.wait(timeout=90)
            # Restart the same save with optional SVC installed: no hard dependency; vanilla stays welcome.
            req=urllib.request.Request('https://api.modrinth.com/v2/project/simple-voice-chat/version',headers={'User-Agent':'VoidFarlands-CI/1.0'})
            with urllib.request.urlopen(req,timeout=60) as r: versions=json.load(r)
            version=next(v for v in versions if '1.21.11' in v['game_versions'] and 'fabric' in v['loaders'] and v['version_type']=='release')
            file=next(f for f in version['files'] if f.get('primary'))
            download(file['url'],path/'mods/voicechat.jar')
            (path/'config/voidfarlands.json').write_text(json.dumps({'requireUnstableGeneration':True,'unstableGenerationEnabled':False,'structureChance':1,'anomaliesEnabled':False,'realitySurgeChance':1}))
            server,q=launch(['java','-Dvoidfarlands.diagnostics=true','-Xmx2G','-jar','fabric-server-launch.jar','nogui'])
            waiting={'Simple Voice Chat deep invisible voice integration loaded','Done ('}
            deadline=time.monotonic()+180
            while waiting and time.monotonic()<deadline:
                try: line=q.get(timeout=1)
                except queue.Empty: continue
                waiting={text for text in waiting if text not in line}
            assert not waiting, 'SVC startup missing '+str(waiting)
            vanilla,vq=launch(['node',str(ROOT/'scripts/vanilla_client.cjs'),str(port),'VoiceVanilla'])
            expect(vq,'VANILLA_CLIENT_READY')
            time.sleep(2)
            cmd('execute in voidfarlands:under_end if block 19997 40 299519 minecraft:amethyst_block run say CAPITAL_NO_REGEN_OK','CAPITAL_NO_REGEN_OK')
            cmd('gamerule voidfarlands:unstable_generation true','true')
            cmd('execute in minecraft:the_nether run forceload add 12500768 0','Marked')
            time.sleep(3)
            cmd('execute in minecraft:the_nether if block 12500772 128 4 minecraft:air run say CONFIG_DISABLED_OK','CONFIG_DISABLED_OK')
            cmd('stop','Stopping the server'); server.wait(timeout=90)
            print('REAL_SERVER_TESTS_PASSED: vanilla login, optional SVC, tab hide/restore, gated +/-12.5M roof, loot, Jigsaw/templates, spaced void-hit transition, capital worldgen/chest loot/full-height/restart persistence.',flush=True)
        finally:
            for p in reversed(processes):
                if p.poll() is None: p.kill(); p.wait()
if __name__=='__main__': main()
