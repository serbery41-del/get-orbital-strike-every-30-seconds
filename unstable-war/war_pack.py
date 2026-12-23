"""War-only namespace: bounded terrain reset, exact imported equipment, lobby and VexBot loop."""
import json,sys
from pathlib import Path
import numpy as np
import nbtlib as n
from war_model import DESTINATIONS,CONTROLS
from import_kits_from_zip import tag
from datapack import rectangles
BOTS=['UW_Spoke','UW_Clown']+[f'UW_{s}{i:02}' for s in 'SC' for i in range(1,5)]

def sign_nbt(pos,label,mode):
    x,y,z=pos
    messages=[{'text':label,'color':'aqua','bold':True,'click_event':{'action':'run_command','command':f'/trigger uw_menu set {mode}'}},{'text':'Click or use gold pad'},{'text':'Kits replace inventory','color':'yellow'},{'text':'and ender chest!','color':'yellow'}]
    return tag({'id':'minecraft:sign','x':x,'y':y,'z':z,'is_waxed':True,'front_text':{'messages':messages,'has_glowing_text':True,'color':'white'}})
def build(model,pack,kits):
    root=pack/'data/unstable_war/function';root.mkdir(parents=True,exist_ok=True)
    def write(name,lines):
        p=root/(name+'.mcfunction');p.parent.mkdir(parents=True,exist_ok=True);p.write_text('\n'.join(lines)+'\n')
    def text(s,color='white',cmd=None):
        x={'text':s,'color':color}
        if cmd:x['click_event']={'action':'run_command','command':cmd}
        return x
    def tell(parts,target='@s'):return 'tellraw '+target+' '+json.dumps(parts,ensure_ascii=False,separators=(',',':'))
    pack.joinpath('pack.mcmeta').write_text(json.dumps({'pack':{'description':'Spoke vs Clown War — real imported kits, Java 26.2','min_format':[107,1],'max_format':[107,1]}}))
    for kind in ['load','tick']:
        p=pack/f'data/minecraft/tags/function/{kind}.json';p.parent.mkdir(parents=True,exist_ok=True);p.write_text(json.dumps({'values':['unstable_war:'+kind]}))
    # Land-only reset. Y160+ (including lobby) is deliberately outside the builder.
    jobs=[];batches=0
    for cz in range(-16,16):
      for cx in range(-16,16):
        x,z=cx*16,cz*16;job=f'build/c{cx}_{cz}';jobs.append(job);commands=[]
        a=np.asarray(model.a[:224,z+256:z+272,x+256:x+272]) # Y -64..159 inclusive
        for start in range(0,224,16):
            for x1,y1,z1,x2,y2,z2,code in rectangles(a[start:start+16]):
                coords=(x+x1,-64+start+y1,z+z1,x+x2,-64+start+y2,z+z2);v=(x2-x1+1)*(y2-y1+1)*(z2-z1+1)
                cmd='fill '+' '.join(map(str,coords))+' '+model.palette[code] if v>1 else 'setblock '+' '.join(map(str,coords[:3]))+' '+model.palette[code]
                commands.append((cmd,v))
        for pos,(label,mode) in model.signs.items():
            if pos[1]<160 and pos[0]//16==cx and pos[2]//16==cz:commands.append(('data merge block '+' '.join(map(str,pos))+' '+sign_nbt(pos,label,mode).snbt(),0))
        groups=[];group=[];volume=0
        for cmd,v in commands:
            if group and (len(group)>=47 or volume+v>8192):groups.append(group);group=[];volume=0
            group.append(cmd);volume+=v
        if group:groups.append(group)
        batches+=len(groups)
        write(job+'/load',[f'forceload add {x} {z}',f'schedule function unstable_war:{job}/wait 1t replace'])
        write(job+'/wait',[f'execute if loaded {x} 64 {z} run function unstable_war:{job}/clean',f'execute unless loaded {x} 64 {z} run schedule function unstable_war:{job}/wait 1t replace'])
        write(job+'/clean',[f'kill @e[type=minecraft:{kind},x={x},y=-64,z={z},dx=15,dy=223,dz=15]' for kind in ['item','end_crystal','tnt','arrow','spectral_arrow','firework_rocket','wind_charge','ender_pearl','experience_orb']]+[f'function unstable_war:{job}/step_0'])
        for i,g in enumerate(groups):write(job+f'/step_{i}',g+[f'schedule function unstable_war:{job}/'+(f'step_{i+1}' if i+1<len(groups) else 'done')+' 1t replace'])
    for i,job in enumerate(jobs):
        cx,cz=map(int,job.split('/c')[1].split('_'));nxt=jobs[i+1]+'/load' if i+1<len(jobs) else 'reset/finish'
        write(job+'/done',[f'forceload remove {cx*16} {cz*16}',f'schedule function unstable_war:{nxt} 1t replace'])
    write('reset_map',['execute unless score #building uw_state matches 1 run function unstable_war:reset/start'])
    write('reset/start',['function unstable_war:war/stop','data remove storage unstable_war:state reset_completed','scoreboard players set #building uw_state 1']+[f'execute as @a[gamemode={mode}] run scoreboard players set @s uw_restore {i}' for i,mode in enumerate(['survival','creative','adventure','spectator'])]+['execute as @a run function unstable_war:tp/to_lobby','gamemode spectator @a',tell([text('Restoring arena in scheduled chunk batches. Lobby is preserved.','yellow')],'@a'),f'schedule function unstable_war:{jobs[0]}/load 1t replace'])
    write('reset/finish',['scoreboard players set #building uw_state 0','execute as @a run function unstable_war:tp/to_lobby']+[f'gamemode {mode} @a[scores={{uw_restore={i}}}]' for i,mode in enumerate(['survival','creative','adventure','spectator'])]+['data modify storage unstable_war:state reset_completed set value 1b',tell([text('War arena restored.','green')],'@a')])
    # Each TP is personal and dimension-explicit; pending requests retry until chunks load.
    for i,(name,(x,y,z,yaw,pitch)) in enumerate(DESTINATIONS.items(),1):
        request=['execute unless entity @s[type=minecraft:player] run return 0']
        if name!='to_lobby':request+=['execute if score #building uw_state matches 1 run return 0']
        request += ['tag @s remove uw_combat','tag @s remove uw_pending','scoreboard players set @s uw_menu 0','scoreboard players set @s uw_cd 60',f'scoreboard players set @s uw_dest {i}','tag @s add uw_pending',f'execute in minecraft:overworld run forceload add {x-4} {z-4} {x+4} {z+4}','execute in minecraft:overworld '+''.join(f'if loaded {xx} {y} {zz} ' for xx,zz in [(x-3,z-3),(x+3,z-3),(x-3,z+3),(x+3,z+3)])+f'run function unstable_war:tp/arrive_{i}']
        write('tp/'+name,request)
        arrival=[f'execute in minecraft:overworld run fill {x-3} {y-1} {z-3} {x+3} {y-1} {z+3} minecraft:reinforced_deepslate',f'execute in minecraft:overworld run fill {x-2} {y} {z-2} {x+2} {y+3} {z+2} minecraft:air','effect give @s minecraft:slow_falling 3 0 true','effect give @s minecraft:resistance 3 4 true',f'execute in minecraft:overworld run tp @s {x+.5} {y} {z+.5} {yaw} {pitch}','scoreboard players set @s uw_dest 0','tag @s remove uw_pending','scoreboard players set @s uw_cd 60']
        if name=='to_lobby':arrival+=['tag @s remove uw_deployed']
        elif name=='spectate_war':arrival+=['gamemode spectator @s']
        else:arrival+=['tag @s add uw_deployed']
        write('tp/arrive_'+str(i),arrival)
    # VexBot names excluded before initial tagging, so fake players aren't sent to lobby.
    human='@a['+','.join('name=!'+b for b in BOTS)+']'
    write('load',[f'scoreboard objectives add {obj} {kind}' for obj,kind in [('uw_state','dummy'),('uw_side','dummy'),('uw_kit','dummy'),('uw_cd','dummy'),('uw_dest','dummy'),('uw_restore','dummy'),('uw_deaths','deathCount'),('uw_menu','trigger'),('uw_pick','trigger'),('uw_page','trigger')]]+['scoreboard players add #building uw_state 0','scoreboard players add #running uw_state 0',f'execute unless score #spokeKit uw_state matches 1.. run scoreboard players set #spokeKit uw_state {kits["spoke"]["id"]}',f'execute unless score #clownKit uw_state matches 1.. run scoreboard players set #clownKit uw_state {kits["clownpierce"]["id"]}','vexbot settings advancedspawn true','vexbot settings autotarget false','vexbot settings silent true','vexbot settings stats false','vexbot settings botleaveondeath true','gamerule minecraft:spawn_mobs false','gamerule minecraft:random_tick_speed 0','gamerule minecraft:command_block_output false','setworldspawn 0 180 0','worldborder center 0 0','worldborder set 512'])
    write('player/init',['tag @s add uw_seen','scoreboard players set @s uw_side 1',f'scoreboard players set @s uw_kit {kits["spoke"]["id"]}','scoreboard players set @s uw_deaths 0','function unstable_war:tp/to_lobby','function unstable_war:ui/home'])
    tick=[f'scoreboard players enable {human} {o}' for o in ['uw_menu','uw_pick','uw_page']]
    tick += [f'execute as {human} unless entity @s[tag=uw_seen] run function unstable_war:player/init','scoreboard players remove @a[scores={uw_cd=1..}] uw_cd 1',f'execute as {human} if score @s uw_deaths matches 1.. unless entity @s[nbt={{Health:0.0f}}] run function unstable_war:player/respawn']
    for i,(name,(x,y,z,yaw,pitch)) in enumerate(DESTINATIONS.items(),1):tick += [f'execute as @a[tag=uw_pending,scores={{uw_dest={i}}}] in minecraft:overworld '+''.join(f'if loaded {xx} {y} {zz} ' for xx,zz in [(x-3,z-3),(x+3,z-3),(x-3,z+3),(x+3,z+3)])+f'run function unstable_war:tp/arrive_{i}']
    actions={1:'ui/spoke',2:'ui/clown',3:'ui/kits_0',4:'ui/war',5:'player/deploy',6:'tp/to_arena_center',7:'tp/spectate_war',8:'reset_map',9:'tp/to_lobby',10:'war/start_duel',11:'war/start_skirmish',12:'war/start_waves',13:'war/stop'}
    for code,action in actions.items():tick += [f'execute as {human} if score @s uw_menu matches {code} run function unstable_war:action/{code}'];write('action/'+str(code),['scoreboard players set @s uw_menu 0','scoreboard players set @s uw_cd 60','function unstable_war:'+action])
    for x,z,label,mode in CONTROLS:
        nearby=human[:-1]+',distance=..5,limit=1,sort=nearest]'
        tick += [f'execute in minecraft:overworld positioned {x+2} 180 {z} if block ~ ~ ~ minecraft:stone_button[powered=true] as {nearby} if score @s uw_cd matches 0 run function unstable_war:action/{mode}']
        tick += [f'execute as {human} at @s if score @s uw_cd matches 0 if dimension minecraft:overworld if entity @s[x={x-1},y=180,z={z+2},dx=2,dy=1,dz=2] run function unstable_war:action/{mode}']
    for x,y,z in [(-144,92,-64),(144,82,64),(0,70,10)]:tick += [f'execute as {human} at @s if score @s uw_cd matches 0 if dimension minecraft:overworld if entity @s[x={x},y={y},z={z},dx=0,dy=1,dz=0] run function unstable_war:action/9']
    for kit in kits.values():
        sid=kit['id'];slug=kit['slug']
        tick += [f'execute as {human} if score @s uw_pick matches {sid} if entity @s[x=-23,y=179,z=-19,dx=46,dy=9,dz=38] if dimension minecraft:overworld run function unstable_war:select/{slug}']
        select=['execute if score #building uw_state matches 1 run return 0',f'scoreboard players set @s uw_kit {sid}','scoreboard players set @s uw_pick 0','function unstable_war:kits/'+slug]
        if kit['side'] in ['spoke','clown']:select += [f'scoreboard players set @s uw_side {1 if kit["side"]=="spoke" else 2}',f'scoreboard players set #{kit["side"]}Kit uw_state {sid}']
        select += [tell([text('Equipped exact archive kit: '+kit['name'],'green')])];write('select/'+slug,select)
    tick+=['scoreboard players set @a[scores={uw_pick=1..}] uw_pick 0']
    catalogue=list(kits.values());pages=[catalogue[i:i+12] for i in range(0,len(catalogue),12)]
    for page,entries in enumerate(pages):
        lines=[tell([text(f'KIT CATALOG {page+1}/{len(pages)} — replaces inventory + echest!','yellow')])]
        for k in entries:lines.append(tell([text('['+k['side'].upper()+'] '+k['name'],'aqua' if k['side']=='spoke' else 'red' if k['side']=='clown' else 'gold',f'/trigger uw_pick set {k["id"]}')]))
        lines.append(tell([text('◀ PREVIOUS  ','white',f'/trigger uw_page set {((page-1)%len(pages))+1}'),text('NEXT ▶','white',f'/trigger uw_page set {((page+1)%len(pages))+1}')]))
        write('ui/kits_'+str(page),lines)
        tick += [f'execute as {human} if score @s uw_page matches {page+1} run function unstable_war:ui/kits_{page}']
    tick += ['scoreboard players set @a[scores={uw_page=1..}] uw_page 0','execute if score #running uw_state matches 1.. run function unstable_war:war/tick']
    write('tick',tick+[f'execute if score #running uw_state matches 0 if entity @a[name={bot}] run vexbot kill {bot}' for bot in BOTS])
    write('player/respawn',['scoreboard players set @s uw_deaths 0','function unstable_war:tp/to_lobby'])
    write('ui/home',[tell([text('SPOKE vs CLOWN WAR\n','gold'),text('[SPOKE] ','aqua','/trigger uw_menu set 1'),text('[CLOWN] ','red','/trigger uw_menu set 2'),text('[KITS] ','yellow','/trigger uw_menu set 3'),text('[WAR MODES]','gold','/trigger uw_menu set 4')])])
    for side,i in [('spoke',1),('clown',2)]:write('ui/'+side,[f'scoreboard players set @s uw_side {i}',tell([text('Selected '+side.upper()+'. Choose a real kit; kit selection also sets that side\'s next hero loadout.','green')]),'function unstable_war:ui/kits_0'])
    write('ui/war',[tell([text('[1v1] ','aqua','/trigger uw_menu set 10'),text('[5v5] ','red','/trigger uw_menu set 11'),text('[10 WAVES] ','gold','/trigger uw_menu set 12'),text('[STOP]','yellow','/trigger uw_menu set 13')])])
    write('player/deploy',['execute if score #building uw_state matches 1 run return 0','execute if entity @s[gamemode=spectator] run gamemode survival @s','function unstable_war:player/apply_selected','execute if score @s uw_side matches 1 run function unstable_war:tp/to_spoke_side','execute if score @s uw_side matches 2 run function unstable_war:tp/to_clown_side'])
    write('player/apply_selected',[f'execute if score @s uw_kit matches {k["id"]} run function unstable_war:kits/{k["slug"]}' for k in kits.values()])
    # Documented VexBot APIs only; kit definitions are also installed in vexbot_kits/.
    setup=['vexbot settings advancedspawn true','vexbot settings autotarget false']
    for team in ['spoke_team','clown_team']:
        setup += [f'vexbot team create {team}',f'vexbot team {team} settings targetplayers false',f'vexbot team {team} settings targetbots true',f'vexbot team {team} settings autotarget true',f'vexbot team {team} settings botleaveondeath true',f'vexbot team {team} settings enderpearl true',f'vexbot team {team} settings usebows true',f'vexbot team {team} settings usecobwebs true',f'vexbot team {team} settings elytramace true',f'vexbot team {team} settings pearlcatch true',f'vexbot team {team} settings buildup true']
    setup += ['vexbot team spoke_team targets addteam clown_team','vexbot team clown_team targets addteam spoke_team']
    write('vex/setup',setup)
    cleanup=['schedule clear unstable_war:war/round','schedule clear unstable_war:war/spawn_support']
    cleanup += [f'schedule clear unstable_war:vex/equip_{i}' for i in range(len(BOTS))]
    cleanup += [f'vexbot kill {b}' for b in BOTS]
    # Scope dropped combat entities to battle bounds, never the lobby or another dimension.
    for kind in ['item','end_crystal','tnt','arrow','spectral_arrow','firework_rocket','wind_charge','ender_pearl','experience_orb']:
        cleanup.append(f'execute in minecraft:overworld run kill @e[type=minecraft:{kind},x=-256,y=-64,z=-256,dx=511,dy=223,dz=511]')
    write('war/cleanup',cleanup)
    write('war/stop',['scoreboard players set #running uw_state 0','function unstable_war:war/cleanup','vexbot team delete spoke_team confirm','vexbot team delete clown_team confirm'])
    for mode,num in [('duel',1),('skirmish',2),('waves',3)]:write('war/start_'+mode,['execute if score #building uw_state matches 1 run return 0','function unstable_war:war/stop','function unstable_war:vex/setup',f'scoreboard players set #running uw_state {num}','scoreboard players set #wave uw_state 1','schedule function unstable_war:war/round 2t replace'])
    write('war/round',['execute if score #building uw_state matches 1 run return 0','scoreboard players set #warm uw_state 160','vexbot spawn UW_Spoke -152 92 -64','vexbot spawn UW_Clown 152 82 64','schedule function unstable_war:vex/equip_0 5t replace','schedule function unstable_war:vex/equip_1 5t replace','execute if score #running uw_state matches 2.. run schedule function unstable_war:war/spawn_support 10t replace'])
    support=[]
    for i,b in enumerate(BOTS[2:],2):
        spoke=b[3]=='S';x,y,z=(-152,92,-64) if spoke else(152,82,64)
        support += [f'vexbot spawn {b} {x+(i%3)-1} {y} {z+(i%3)-1}',f'schedule function unstable_war:vex/equip_{i} 5t replace']
    write('war/spawn_support',support)
    for i,b in enumerate(BOTS):
        spoke=i==0 or(i>=2 and b[3]=='S');side='spoke' if spoke else 'clown';team=side+'_team'
        lines=[f'execute unless entity @a[name={b}] if score #running uw_state matches 1.. run schedule function unstable_war:vex/equip_{i} 10t replace',f'execute unless entity @a[name={b}] run return 0',f'tag {b} add uw_bot']
        if i<2:lines += [f'execute as @a[name={b}] if score #{side}Kit uw_state matches {k["id"]} run function unstable_war:kits/{k["slug"]}' for k in kits.values()]
        else:lines += [f'execute as @a[name={b}] run function unstable_war:kits/'+('nullspokearmy' if spoke else 'lawsoliderhq_'+str((i-2)%4+2))]
        lines += [f'effect give {b} minecraft:resistance 5 4 true',f'vexbot team join {team} {b}',f'vexbot goto {b} '+('-20 70 0 then attack UW_Clown' if spoke else '20 70 0 then attack UW_Spoke')]
        write('vex/equip_'+str(i),lines)
    write('war/tick',['execute if score #warm uw_state matches 1.. run scoreboard players remove #warm uw_state 1','execute if score #warm uw_state matches 0 unless entity @a[team=spoke_team] run function unstable_war:war/end_round','execute if score #warm uw_state matches 0 unless entity @a[team=clown_team] run function unstable_war:war/end_round'])
    # VexBot teams are independent of vanilla teams: membership tags are used below.
    # Replace vanilla-team selectors with explicit stable bot tags.
    for i,b in enumerate(BOTS):
        f=root/f'vex/equip_{i}.mcfunction';s=f.read_text();side='spoke' if i==0 or(i>=2 and b[3]=='S') else 'clown';f.write_text(s+f'tag {b} add uw_{side}_bot\n')
    write('war/tick',['execute if score #warm uw_state matches 1.. run scoreboard players remove #warm uw_state 1','execute if score #warm uw_state matches 0 unless entity @a[tag=uw_spoke_bot] run function unstable_war:war/end_round','execute if score #warm uw_state matches 0 unless entity @a[tag=uw_clown_bot] run function unstable_war:war/end_round'])
    write('war/end_round',['scoreboard players set #warm uw_state 200','execute if score #running uw_state matches 3 if score #wave uw_state matches ..9 run return run function unstable_war:war/next_wave',tell([text('War round complete. Choose another mode in the lobby.','gold')],'@a'),'function unstable_war:war/stop'])
    write('war/next_wave',['function unstable_war:war/cleanup','scoreboard players add #wave uw_state 1','schedule function unstable_war:war/round 40t replace'])
    manifest={'minecraft':'26.2','namespace':'unstable_war','dimensions':'minecraft:overworld','bounds':[[-256,-64,-256],[255,159,255]],'lobby_excluded_from_reset':True,'destinations':DESTINATIONS,'controls':CONTROLS,'kits':len(kits),'palette':model.palette,'reset':{'jobs':len(jobs),'batches':batches,'max_commands':48,'max_block_positions_per_batch':8192,'max_fill_volume':4096},'bots':BOTS,'kit_selection_note':'Selecting an archive kit replaces all player inventory, armor, offhand and ender-chest slots. Side kits set global next-match hero defaults.'}
    (pack/'war-manifest.json').write_text(json.dumps(manifest,indent=2)+'\n')
    return manifest
