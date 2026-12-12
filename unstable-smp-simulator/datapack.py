"""Bounded scheduled reset functions and documented VexBot command adapter."""
import json,math
from pathlib import Path
import numpy as np
import nbtlib as n
from map_model import MIN,SIZE,BOTTOM,TOP,HEIGHT,kit_items,stack
from world_io import block_entities,chest_nbt,sign_nbt,tag
MAX_COMMANDS=64
MAX_BLOCKS=8192

def snbt(v):return (v if isinstance(v,n.Base) else tag(v)).snbt()
def item_spec(item):
    comp=item.get('components',{});return item['id']+('['+','.join(k+'='+snbt(v) for k,v in comp.items())+']' if comp else '')+' '+str(item.get('count',1))
def rectangles(a):
    """Lossless 3D greedy coalescing, never a fill volume above one 16^3 section."""
    if np.all(a==a.flat[0]):yield (0,0,0,a.shape[2]-1,a.shape[0]-1,a.shape[1]-1,int(a.flat[0]));return
    for y,layer in enumerate(a):
        # Rerun compact row merging, collecting all rectangles for this layer.
        pending={};layer_rects=[]
        for z,row in enumerate(layer):
            changes=np.r_[0,np.flatnonzero(row[1:]!=row[:-1])+1,len(row)];new={}
            for x1,x2 in zip(changes[:-1],changes[1:]):
                k=(int(x1),int(x2-1),int(row[x1]));rect=pending.pop(k,[k[0],k[1],z,z,k[2]]);rect[3]=z;new[k]=rect
            layer_rects.extend(pending.values());pending=new
        layer_rects.extend(pending.values())
        current={tuple(r) for r in layer_rects}
        if y==0:run={k:[0,0] for k in current}
        else:
            for k in list(run):
                if k not in current:
                    y1,y2=run.pop(k);x1,x2,z1,z2,code=k;yield(x1,y1,z1,x2,y2,z2,code)
            for k in current:
                if k in run:run[k][1]=y
                else:run[k]=[y,y]
    for k,(y1,y2) in run.items():
        x1,x2,z1,z2,code=k;yield(x1,y1,z1,x2,y2,z2,code)

def build(model,root):
    root.mkdir(parents=True,exist_ok=True);func=root/'data/unstable_sim/function';func.mkdir(parents=True,exist_ok=True)
    def write(name,lines):
        p=func/(name+'.mcfunction');p.parent.mkdir(parents=True,exist_ok=True);p.write_text('\n'.join(lines)+'\n')
    (root/'pack.mcmeta').write_text(json.dumps({'pack':{'description':'Unstable SMP — six-zone battle simulator, Java 26.2','min_format':[107,1],'max_format':[107,1]}},indent=2)+'\n')
    for name in ['load','tick']:
        p=root/f'data/minecraft/tags/function/{name}.json';p.parent.mkdir(parents=True,exist_ok=True);p.write_text(json.dumps({'values':['unstable_sim:'+name]})+'\n')
    sectors={i:[] for i in range(1,7)};volumes=0;batches=0
    for cz in range(-16,16):
      for cx in range(-16,16):
        x,z=cx*16,cz*16;sector=2 if x<-80 else 4 if x>=144 else 5 if z>=112 else 3 if x>=64 else 1
        ranges=[(sector,BOTTOM,TOP)]
        if -2<=cx<=1 and -2<=cz<=1:ranges=[(sector,BOTTOM,159),(6,160,TOP)]
        for sec,low,high in ranges:
            job=f'build/c{cx}_{cz}_{sec}';commands=[]
            a=np.asarray(model.a[low-BOTTOM:high-BOTTOM+1,z-MIN:z-MIN+16,x-MIN:x-MIN+16])
            for start in range(0,len(a),16):
                part=a[start:start+16]
                for x1,y1,z1,x2,y2,z2,code in rectangles(part):
                    xx1,xx2=x+x1,x+x2;yy1,yy2=low+start+y1,low+start+y2;zz1,zz2=z+z1,z+z2
                    volume=(x2-x1+1)*(y2-y1+1)*(z2-z1+1)
                    cmd=f'fill {xx1} {yy1} {zz1} {xx2} {yy2} {zz2} {model.palette[code]}' if volume>1 else f'setblock {xx1} {yy1} {zz1} {model.palette[code]}'
                    commands.append((cmd,volume));volumes+=volume
            for be in block_entities(model,cx,cz):
                yy=int(be['y'])
                if low<=yy<=high:commands.append((f'data merge block {int(be["x"])} {yy} {int(be["z"])} '+be.snbt(),0))
            groups=[];group=[];budget=0
            for cmd,volume in commands:
                if group and (len(group)>=MAX_COMMANDS-1 or budget+volume>MAX_BLOCKS):groups.append(group);group=[];budget=0
                group.append(cmd);budget+=volume
            if group:groups.append(group)
            sectors[sec].append(job);batches+=len(groups)
            write(job+'/load',[f'forceload add {x} {z}',f'schedule function unstable_sim:{job}/wait 1t replace'])
            write(job+'/wait',[f'execute if loaded {x} 64 {z} run function unstable_sim:{job}/step_0',f'execute unless loaded {x} 64 {z} run schedule function unstable_sim:{job}/wait 1t replace'])
            for i,group in enumerate(groups):write(job+f'/step_{i}',group+[f'schedule function unstable_sim:{job}/'+(f'step_{i+1}' if i+1<len(groups) else 'done')+' 1t replace'])
    for sec,jobs in sectors.items():
        write(f'build_sector_{sec}',[f'function unstable_sim:{jobs[0]}/load'])
        for i,job in enumerate(jobs):
            nxt=f'{jobs[i+1]}/load' if i+1<len(jobs) else f'build_sector_{sec+1}' if sec<6 else 'reset/finish'
            cx,cz,_=map(int,job.split('/c')[1].split('_'))
            write(job+'/done',[f'forceload remove {cx*16} {cz*16}',f'schedule function unstable_sim:{nxt} 1t replace'])
    write('rebuild_all',['execute unless score #building us_sim matches 1 run function unstable_sim:reset/start'])
    capture=[f'execute as @a[gamemode={mode}] run scoreboard players set @s us_restore {i}' for i,mode in enumerate(['survival','creative','adventure','spectator'])]
    write('reset/start',['data remove storage unstable_sim:state reset_completed','function unstable_sim:scenario/stop','scoreboard players set #building us_sim 1']+capture+['gamemode spectator @a','tp @a 0 177 0','kill @e[tag=unstable_sim_preview]','schedule function unstable_sim:build_sector_1 1t replace'])
    write('reset/finish',['function unstable_sim:lobby/previews','scoreboard players set #building us_sim 0','tp @a 0 176 0']+[f'gamemode {mode} @a[scores={{us_restore={i}}}]' for i,mode in enumerate(['survival','creative','adventure','spectator'])]+['data modify storage unstable_sim:state reset_completed set value 1b'])
    previews=['kill @e[tag=unstable_sim_preview]']
    for x,y,z,kind in model.previews:
        nbt=tag({'NoGravity':True,'Invulnerable':True,'ShowArms':True,'Tags':['unstable_sim_preview'],'CustomName':{'text':kind.upper(),'color':'aqua'},'CustomNameVisible':True,'equipment':{'chest':stack('iron_chestplate' if kind=='law' else 'netherite_chestplate',ench={'protection':4}),'mainhand':kit_items(kind)[0]}})
        previews.append(f'summon minecraft:armor_stand {x+.5} {y+.1} {z+.5} '+nbt.snbt())
    write('lobby/previews',previews)
    write('load',['scoreboard objectives add us_sim dummy','scoreboard objectives add us_menu trigger','scoreboard objectives add us_restore dummy','scoreboard players add #building us_sim 0','scoreboard players set #mode us_sim 0','scoreboard players set #cooldown us_sim 0','gamerule minecraft:send_command_feedback false','gamerule minecraft:command_block_output false','gamerule minecraft:advance_time false','gamerule minecraft:advance_weather false','gamerule minecraft:spawn_mobs false','gamerule minecraft:random_tick_speed 0','setworldspawn 0 176 0','worldborder center 0 0','worldborder set 512','time set noon','function unstable_sim:vex/init'])
    tick=['scoreboard players enable @a us_menu','execute if score #cooldown us_sim matches 1.. run scoreboard players remove #cooldown us_sim 1']
    for i,name in [(1,'duel'),(2,'waves'),(3,'chaos'),(4,'reset')]:
        action='rebuild_all' if i==4 else 'scenario/'+name
        tick += [f'execute as @a[scores={{us_menu={i}}}] unless score #building us_sim matches 1 run function unstable_sim:{action}']
        x=(-18,-6,6,18)[i-1]
        tick += [f'execute positioned {x} 176 10 if block ~ ~ ~ minecraft:stone_button[powered=true] as @a[distance=..6,limit=1,sort=nearest] if score #cooldown us_sim matches 0 unless score #building us_sim matches 1 run function unstable_sim:menu/{name}']
        write('menu/'+name,['scoreboard players set #cooldown us_sim 30','function unstable_sim:'+action])
    tick+=['scoreboard players set @a[scores={us_menu=1..}] us_menu 0','execute if score #mode us_sim matches 2 if score #spawning us_sim matches 0 unless entity @a[tag=us_law] if score #wave us_sim matches ..24 run function unstable_sim:law/next_wave','execute as @a[name=US_Wemmbu,y=-64,dy=127] at @s unless score #recovery us_sim matches 1.. run function unstable_sim:vex/recover','execute if score #recovery us_sim matches 1.. run scoreboard players remove #recovery us_sim 1']
    write('tick',tick)
    vex(write)
    manifest={'format':1,'minecraft':'26.2','data_version':4903,'bounds':[[-256,-64,-256],[255,207,255]],'lobby':[0,175,0],'palette':model.palette,'chests':[list(p)+[k] for p,k in model.chests.items()],'reset':{'max_commands_per_batch':MAX_COMMANDS,'max_blocks_per_batch':MAX_BLOCKS,'jobs':sum(map(len,sectors.values())),'batches':batches,'voxels':volumes,'note':'All chunks, including air, are restored incrementally. One explicitly force-loaded reset chunk at a time; existing admin tickets at the same coordinates are not distinguishable.'}}
    (root/'map_manifest.json').write_text(json.dumps(manifest,indent=2)+'\n')
    return manifest

def vex(write):
    # Commands follow the publisher's 3.x reference. No nonexistent /vexbot ai or kit aliases.
    write('vex/init',['vexbot settings advancedspawn true','vexbot settings stats false','vexbot settings silent true','vexbot settings autotarget false','vexbot settings botleaveondeath true','vexbot settings botadvancements false','vexbot settings botspawnmobs false'])
    teams=['US_Wemmbu','US_Flame','US_Wraith','US_LawBridge','US_LawSea']
    settings={'US_Wemmbu':{'pearlcatch':True,'elytramace':True,'elytraglide':True,'usecobwebs':True,'enderpearl':True,'retreat':False},'US_Flame':{'usebows':True,'offhand':'totem','usepotions':True,'enderpearl':True,'usecobwebs':False},'US_Wraith':{'riptideanywhere':False,'retreat':True,'usepotions':True,'speednojump':True},'US_LawBridge':{'buildup':True,'chasespread':True,'usebows':True,'bridgemode':'ninja'},'US_LawSea':{'buildup':True,'chasespread':True,'usebows':True,'bridgemode':'ninja'}}
    setup=['function unstable_sim:vex/init']
    for team in teams:
        setup += [f'vexbot team create {team}',f'vexbot team {team} settings targetplayers false',f'vexbot team {team} settings targetbots true',f'vexbot team {team} settings autotarget true',f'vexbot team {team} settings botleaveondeath true',f'vexbot team {team} settings doblockexplosion true']
        for k,v in settings[team].items():setup.append(f'vexbot team {team} settings {k} '+(str(v).lower() if isinstance(v,bool) else str(v)))
    write('vex/setup',setup)
    names=['US_Wemmbu','US_Flame','US_Wraith']+[f'US_Law_{i:02}' for i in range(1,41)]
    stop=['scoreboard players set #mode us_sim 0','scoreboard players set #spawning us_sim 0']
    # Invalidate scheduled spawns/equips without removing other players or other VexBot teams.
    for mode in ['duel','waves','chaos']:stop += [f'schedule clear unstable_sim:scenario/{mode}_start']
    for i in range(1,41):stop += [f'schedule clear unstable_sim:law/spawn_{i}',f'schedule clear unstable_sim:vex/equip_law_{i:02}']
    for kind in ['wemmbu','flame','wraith']:stop += [f'schedule clear unstable_sim:vex/equip_{kind}']
    stop += [f'vexbot kill {name}' for name in names]+[f'vexbot team delete {team} confirm' for team in teams]
    write('scenario/stop',stop)
    for mode,modeid in [('duel',1),('waves',2),('chaos',3)]:
        write('scenario/'+mode,['function unstable_sim:scenario/stop','function unstable_sim:vex/setup',f'scoreboard players set #mode us_sim {modeid}','scoreboard players set #recovery us_sim 0','schedule function unstable_sim:scenario/'+mode+'_start 2t replace'])
        lines=['vexbot spawn US_Wemmbu -8 75 12','vexbot spawn US_Flame 8 75 28','schedule function unstable_sim:vex/equip_wemmbu 40t replace','schedule function unstable_sim:vex/equip_flame 40t replace']
        if mode=='chaos':lines += ['vexbot spawn US_Wraith -90 63 20','schedule function unstable_sim:vex/equip_wraith 40t replace']
        if mode!='duel':
            if mode=='waves':lines += ['vexbot team US_Wemmbu allies add US_Flame']
            lines += ['vexbot team US_LawBridge allies add US_LawSea','scoreboard players set #wave us_sim 0','function unstable_sim:law/next_wave']
        write('scenario/'+mode+'_start',lines)
    def equip(name,kind,team,law=False):
        lines=[f'execute unless entity @a[name={name}] run schedule function unstable_sim:vex/equip_'+(f'law_{int(name[-2:]):02}' if law else kind)+' 20t replace']
        # Each command is entity-guarded, so asynchronous VexBot creation does not lose equipment.
        cmds=[f'tag {name} add '+('us_law' if law else 'us_actor'),f'vexbot team join {team} {name}']
        for i,it in enumerate(kit_items(kind)[:27]):
            slot=f'hotbar.{i}' if i<9 else f'inventory.{i-9}'
            cmds.append(f'item replace entity {name} {slot} with '+item_spec(it))
        for part in ['head','chest','legs','feet']:
            piece={'head':'helmet','chest':'chestplate','legs':'leggings','feet':'boots'}[part]
            cmds.append(f'item replace entity {name} armor.{part} with '+item_spec(stack(('iron_' if law else 'netherite_')+piece,ench={'protection':2 if law else 4,'unbreaking':3})))
        cmds += [f'item replace entity {name} weapon.offhand with minecraft:totem_of_undying']
        if kind=='wraith':cmds += [f'effect give {name} minecraft:speed infinite 1 true']
        if law:
            target='70 87 0' if team=='US_LawBridge' else '-95 63 15'
            cmds += [f'vexbot goto {name} {target} then attack US_Wemmbu']
        lines += [f'execute if entity @a[name={name}] run '+cmd for cmd in cmds]
        return lines
    for name,kind,team in [('US_Wemmbu','wemmbu','US_Wemmbu'),('US_Flame','flame','US_Flame'),('US_Wraith','wraith','US_Wraith')]:write('vex/equip_'+kind,equip(name,kind,team))
    write('vex/recover',['scoreboard players set #recovery us_sim 60','vexbot goto US_Wemmbu 0 75 0 then attack US_Flame'])
    write('law/next_wave',['scoreboard players add #wave us_sim 1','scoreboard players set #spawning us_sim 1','schedule function unstable_sim:law/spawn_1 40t replace'])
    for i in range(1,41):
        name=f'US_Law_{i:02}';team='US_LawBridge' if i<=20 else 'US_LawSea';x,z=(124,-60) if i%3==0 else (124,55) if i%3==1 else(202,119)
        # On-deck, not on top of a mast. Two spawn lanes; route orders trigger the native AI.
        write(f'law/spawn_{i}',[f'vexbot spawn {name} {x+3} 63 {z+(i%5)-2}',f'schedule function unstable_sim:vex/equip_law_{i:02} 40t replace']+([f'schedule function unstable_sim:law/spawn_{i+1} 4t replace'] if i<40 else ['scoreboard players set #spawning us_sim 0']))
        write(f'vex/equip_law_{i:02}',equip(name,'law',team,True))
