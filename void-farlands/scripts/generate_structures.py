#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-3.0-only
# Adapted template assets: TelepathicGrunt and Repurposed Structures contributors.
"""Offline, deterministic adaptations of pinned LGPL-3.0 Repurposed Structures NBTs.
Source templates, checksum manifest, credits and licenses live in structures/upstream.
No entities, redstone, liquids, spawners, commands, external loot tables or mod blocks.
"""
import gzip
import struct
import json
import hashlib
from pathlib import Path
from nbt_templates import load
from generate_loot import generate as generate_loot

PROJECT=Path(__file__).resolve().parents[1]
ROOT=PROJECT/'src/main/resources/data/voidfarlands/structure'
UPSTREAM=PROJECT/'structures/upstream'

def string(s):
    b=s.encode(); return struct.pack('>H',len(b))+b

def payload(t,v):
    if t==3: return struct.pack('>i',v)
    if t==4: return struct.pack('>q',v)
    if t==8: return string(v)
    if t==9:
        st,vs=v
        return bytes([st])+struct.pack('>i',len(vs))+b''.join(payload(st,x) for x in vs)
    if t==10: return b''.join(bytes([tt])+string(k)+payload(tt,x) for k,(tt,x) in v.items())+b'\0'
    raise ValueError(t)

def state(text):
    name,_,props=text.partition('[')
    doc={'Name':(8,'minecraft:'+name)}
    if props: doc['Properties']=(10,{k:(8,v) for k,v in (p.split('=') for p in props.rstrip(']').split(','))})
    return doc

class Structure:
    def __init__(self,size): self.size=size; self.blocks={}
    def put(self,x,y,z,b):
        assert all(0<=v<bound for v,bound in zip((x,y,z),self.size)),(self.size,x,y,z)
        self.blocks[x,y,z]=b
    def box(self,x1,y1,z1,x2,y2,z2,b):
        for x in range(x1,x2+1):
            for y in range(y1,y2+1):
                for z in range(z1,z2+1): self.put(x,y,z,b)
    def paste(self,name,offset=(0,0,0),nether=False):
        doc=load(UPSTREAM/(name+'.nbt'))
        palette=[]
        replace={'cave_air':'air','jigsaw':'air','structure_block':'air','structure_void':'air',
            'spawner':'chiseled_polished_blackstone','shulker_box':'chest',
            'yellow_wool':'purpur_block','lava':'sea_lantern','water':'air','fire':'air',
            'sticky_piston':'polished_blackstone_bricks','piston':'polished_blackstone_bricks',
            'tripwire':'air','tripwire_hook':'air','redstone_wire':'air','repeater':'air',
            'polished_blackstone_button':'air','dispenser':'polished_blackstone_bricks'}
        dark={'purpur_block':'polished_blackstone_bricks','purpur_pillar':'polished_basalt',
            'purpur_stairs':'polished_blackstone_brick_stairs','purpur_slab':'polished_blackstone_brick_slab',
            'magenta_concrete':'crying_obsidian','purple_concrete':'blackstone',
            'end_stone_brick_wall':'polished_blackstone_brick_wall','end_rod':'sea_lantern'}
        for entry in doc['palette']:
            name=entry['Name'].removeprefix('minecraft:')
            props=entry.get('Properties',{}).copy()
            new=replace.get(name,name)
            if name.endswith('banner'): new='air'
            if nether: new=dark.get(new,new)
            # Properties only transfer between compatible shapes. Never retain lava levels,
            # jigsaw orientations, shulker facing or banner rotation on replacement cubes.
            if new!=name and not (name.endswith(('stairs','slab','wall','pillar')) and new.endswith(('stairs','slab','wall','basalt'))): props={}
            props.pop('waterlogged',None)
            text=new+('['+','.join(k+'='+v for k,v in sorted(props.items()))+']' if props else '')
            palette.append(text)
        for block in doc['blocks']:
            pos=tuple(int(block['pos'][i])+offset[i] for i in range(3))
            self.put(*pos,palette[block['state']])
        return self
    def island(self,cx,cz,r,top):
        # Layered tapered End-stone underside, not a rectangular floating slab.
        for y in range(top+1):
            radius=max(2,r-(top-y)*2)
            for x in range(cx-radius,cx+radius+1):
                for z in range(cz-radius,cz+radius+1):
                    if (x-cx)**2+(z-cz)**2 <= radius*radius:
                        self.put(x,y,z,'end_stone' if y<top else 'end_stone_bricks')
    def save(self,name):
        # Every bridge also has a modest supply chest; source schematics had none.
        if name.startswith('ruined_bridge'):
            self.box(2,5,2,4,5,4,'obsidian');self.box(2,6,2,4,8,4,'air');self.put(3,6,3,'chest')
        palette=sorted(set(self.blocks.values())); indices={s:i for i,s in enumerate(palette)}; blocks=[]
        for pos,b in sorted(self.blocks.items()):
            entry={'pos':(9,(3,pos)), 'state':(3,indices[b])}
            if b.split('[')[0]=='chest':
                entry['nbt']=(10,{'id':(8,'minecraft:chest'),'LootTable':(8,'voidfarlands:chests/'+name.removesuffix('_fractured').removesuffix('_arcane'))})
            blocks.append(entry)
        doc={'DataVersion':(3,4671),'size':(9,(3,self.size)), 'palette':(9,(10,[state(b) for b in palette])), 'blocks':(9,(10,blocks)), 'entities':(9,(10,[]))}
        ROOT.mkdir(parents=True,exist_ok=True)
        (ROOT/(name+'.nbt')).write_bytes(gzip.compress(b'\x0a\x00\x00'+payload(10,doc),mtime=0))
        print(name,self.size,len(blocks),'template cells')
        if not name.endswith(('_fractured','_arcane')):
            self.variants(name)
        return {'size':self.size,'cells':len(blocks),'solid':sum(not b.startswith('air') for b in self.blocks.values()),'palette':len(palette)}

    def variants(self,name):
        import copy
        # Geometry changes, not just palette swaps: broken roofs/wings vs. arcane galleries.
        for variant in ('fractured','arcane'):
            s=copy.deepcopy(self)
            w,h,d=s.size
            if variant=='fractured':
                for (x,y,z),block in list(s.blocks.items()):
                    if block.startswith('chest'): continue
                    # A diagonal upper collapse removes a coherent corner/roof section.
                    if y>h//2 and x>w//2 and z>d//2 and x+z>w//2+d//2+4:
                        s.blocks[x,y,z]='air'
                for x in range(2,min(w-2,9)):
                    s.put(x,2,2,'crying_obsidian' if x%3==0 else 'cracked_polished_blackstone_bricks')
            else:
                # Interior/terrace shrine with six columns, an open nave and luminous lintels.
                floor=6 if not name.startswith('farlands') else 3
                for x in (2,w-3):
                    for z in (2,d//2,d-3):
                        s.box(x,floor,z,x,min(floor+5,h-2),z,'purpur_pillar' if not name.startswith('farlands') else 'polished_basalt')
                        s.put(x,min(floor+6,h-1),z,'sea_lantern')
                for z in range(3,d-3):
                    s.put(w//2,floor-1,z,'amethyst_block')
                # An alternate entrance/aisle opens through the side wall.
                s.box(0,floor, d//2-1,min(4,w-1),floor+2,d//2+1,'air')
            # Preserve authored chest positions if an alternate aisle crosses them.
            for pos,block in self.blocks.items():
                if block.startswith('chest'): s.blocks[pos]=block
            s.save(name+'_'+variant)


def generate():
    manifest=json.loads((UPSTREAM/'manifest.json').read_text())
    for name,source in manifest['templates'].items():
        assert hashlib.sha256((UPSTREAM/(name+'.nbt')).read_bytes()).hexdigest()==source['sha256'],name+' source checksum mismatch'
    report={}
    # Dark three-level watchtower with a layered podium, open balconies and fractured crown.
    s=Structure((15,36,15))
    s.box(2,0,2,12,1,12,'obsidian');s.box(3,2,3,11,2,11,'polished_blackstone_bricks')
    s.paste('end_watchtower',(0,3,0),nether=True)
    for x,z,h in ((3,3,34),(11,3,31),(3,11,29),(11,11,33)):
        s.box(x,22,z,x,h,z,'polished_basalt');s.put(x,h+1,z,'crying_obsidian')
    s.box(4,0,4,10,0,10,'obsidian');s.put(7,4,7,'chest')
    report['farlands_monolith']=s.save('farlands_monolith')
    # A real temple base, with disabled traps and a carved broken obelisk on its upper shrine.
    s=Structure((15,35,15));s.paste('nether_temple',(1,0,0))
    s.box(4,0,4,10,0,10,'obsidian')
    for y in range(14,31):
        r=2 if y<25 else 1
        for x in range(7-r,8+r):
            for z in range(7-r,8+r):
                if x in (7-r,7+r) or z in (7-r,7+r):
                    s.put(x,y,z,'crying_obsidian' if x==7 and z==7-r else 'polished_blackstone_bricks')
    s.box(7,31,7,7,33,7,'obsidian');s.put(8,30,7,'crying_obsidian')
    for y in range(15,29): s.put(7,y,5 if y<25 else 6,'crying_obsidian')
    for x,z in ((3,3),(11,3),(3,11),(11,11)):
        s.box(x,13,z,x,21,z,'polished_basalt');s.put(x,22,z,'crying_obsidian')
    report['farlands_spire']=s.save('farlands_spire')
    # End pyramid sanctuary framed by four carved columns on a tapered floating island.
    s=Structure((31,27,31));s.island(15,15,15,5);s.paste('end_pyramid',(5,6,5))
    for x,z in ((0,0),(25,0),(0,25),(25,25)):
        s.box(x,5,z,x+5,6,z+5,'obsidian');s.paste('end_pillar',(x,7,z))
        s.put(x+2,22,z+2,'sea_lantern')
    # Entrance promenade and a visible, reachable central offering chest.
    s.box(13,6,0,17,6,6,'purpur_block');s.box(14,7,0,16,10,8,'air')
    s.box(14,6,9,16,6,11,'obsidian');s.box(14,7,9,16,10,11,'air');s.put(15,7,10,'chest')
    report['void_sanctum']=s.save('void_sanctum')
    # Two authored elevated bridge spans, with a deliberate fracture in the middle.
    s=Structure((18,18,39));s.paste('end_bridge');s.paste('end_bridge',(0,0,18))
    for z in (18,19):
        for x in range(7,11):
            for y in range(5,12): s.put(x,y,z,'air')
    report['ruined_bridge']=s.save('ruined_bridge')
    # Ring of architectural pillars surrounding a suspended stepped obelisk.
    s=Structure((23,30,23));s.island(11,11,11,4)
    for x,z in ((1,1),(16,1),(1,16),(16,16)): s.paste('end_pillar',(x,5,z))
    for y in range(10,27):
        radius=3 if y<22 else 2
        for x in range(11-radius,12+radius):
            for z in range(11-radius,12+radius):
                if abs(x-11)+abs(z-11)<=radius+1:
                    s.put(x,y,z,'obsidian' if y%5 else 'purpur_block')
    s.put(11,27,11,'sea_lantern');s.put(11,5,11,'chest')
    report['suspended_monolith']=s.save('suspended_monolith')
    # Glass-fronted two-storey archive vault, using the actual authored stronghold library.
    s=Structure((23,21,23));s.island(11,11,11,4);s.paste('end_library',(4,5,4))
    s.box(10,5,0,12,5,5,'purpur_block');s.box(10,6,4,12,8,5,'air')
    for x,z in ((3,3),(19,3),(3,18),(19,18)):
        s.box(x,5,z,x,16,z,'purpur_pillar');s.put(x,17,z,'sea_lantern')
    for y in (6,7):
        s.box(6,y,7,6,y,12,'bookshelf');s.box(16,y,7,16,y,12,'bookshelf')
    # Cut tall framed windows into the source library's blank defensive shell.
    for z in (4,17):
        for x1 in (6,13):
            s.box(x1,8,z,x1+3,12,z,'purple_stained_glass')
            for x in (x1-1,x1+4): s.box(x,6,z,x,14,z,'purpur_pillar')
    for x in (4,18):
        for z1 in (7,12):
            s.box(x,8,z1,x,12,z1+2,'purple_stained_glass')
            for z in (z1-1,z1+3): s.box(x,6,z,x,14,z,'purpur_pillar')
    s.box(3,15,3,19,15,18,'end_stone_bricks')
    for y in range(16,20):
        inset=y-15
        s.box(3+inset,y,3+inset,19-inset,y,18-inset,'purpur_block')
    s.box(8,20,8,14,20,13,'purpur_slab[type=bottom]')
    s.box(10,5,8,12,5,10,'obsidian');s.box(10,6,8,12,8,10,'air');s.put(11,6,9,'chest')
    report['loot_vault']=s.save('loot_vault')
    generate_loot()
    (ROOT.parent/'structure_manifest.json').write_text(json.dumps(report,indent=2)+'\n')

if __name__=='__main__': generate()
