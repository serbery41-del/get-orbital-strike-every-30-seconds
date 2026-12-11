#!/usr/bin/env python3
"""Dependency-free, deterministic Java NBT structure authoring (1.21.11 data version 4671).
Only vanilla palettes. Air is explicit where chambers must be clear. No entities.
"""
import gzip
import struct
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / 'src/main/resources/data/voidfarlands/structure'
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
class Structure:
    def __init__(self,size): self.size=size; self.blocks={}
    def put(self,x,y,z,b): self.blocks[x,y,z]=b
    def box(self,x1,y1,z1,x2,y2,z2,b):
        for x in range(x1,x2+1):
            for y in range(y1,y2+1):
                for z in range(z1,z2+1): self.put(x,y,z,b)
    def save(self,name,loot=False):
        palette=sorted(set(self.blocks.values())); blocks=[]
        for pos,b in sorted(self.blocks.items()):
            entry={'pos':(9,(3,pos)), 'state':(3,palette.index(b))}
            if b=='chest': entry['nbt']=(10,{'id':(8,'minecraft:chest'),'LootTable':(8,'voidfarlands:chests/'+('farlands' if name.startswith('farlands') else 'void_vault'))})
            blocks.append(entry)
        doc={'DataVersion':(3,4671),'size':(9,(3,self.size)), 'palette':(9,(10,[{'Name':(8,'minecraft:'+b)} for b in palette])), 'blocks':(9,(10,blocks)), 'entities':(9,(10,[]))}
        raw=b'\x0a\x00\x00'+payload(10,doc)
        ROOT.mkdir(parents=True,exist_ok=True)
        (ROOT/(name+'.nbt')).write_bytes(gzip.compress(raw,mtime=0))
        print(name, len(blocks), 'blocks')

def generate():
    for name,h in [('farlands_monolith',49),('farlands_spire',34),('suspended_monolith',28)]:
        s=Structure((15,h,15))
        for y in range(h):
            radius=max(1,5-y//11)
            cx=7+(y//7%3)-1
            for x in range(cx-radius,cx+radius+1):
                for z in range(7-radius,8+radius):
                    if (x*13+z*7+y*3)%19<3 or y%13==9: continue
                    s.put(x,y,z,['obsidian','blackstone','crying_obsidian'][(x+z+y//4)%3])
        s.box(4,0,4,10,1,10,'obsidian')
        if name=='farlands_monolith': s.put(7,2,7,'chest')
        s.save(name)
    s=Structure((15,15,15))
    s.box(0,0,0,14,1,14,'end_stone_bricks'); s.box(1,2,1,13,12,13,'air')
    for x in (1,6,8,13):
        for z in (1,13): s.box(x,2,z,x,11,z,'purpur_pillar')
    for x in (1,13):
        for z in (6,8): s.box(x,2,z,x,11,z,'obsidian')
    s.box(0,12,0,14,12,14,'purpur_block'); s.box(3,13,3,11,13,11,'obsidian')
    s.box(5,2,5,9,2,9,'obsidian'); s.put(7,3,7,'chest'); s.put(7,11,7,'sea_lantern'); s.save('void_sanctum')
    s=Structure((15,8,15))
    for x in range(15):
        for z in range(5,10):
            if (x*3+z)%13!=0: s.put(x,3,z,'purpur_block' if x%3 else 'obsidian')
        for z in (4,10):
            if x%5!=2: s.put(x,4,z,'end_stone_brick_wall')
        if x in (1,7,13):
            for z in (4,10): s.box(x,0,z,x,3,z,'obsidian')
    s.save('ruined_bridge')
    s=Structure((13,11,13)); s.box(0,0,0,12,9,12,'obsidian'); s.box(1,1,1,11,8,11,'air')
    s.box(0,1,5,1,3,7,'air'); s.box(3,1,3,9,1,9,'purpur_block')
    for x,z in ((3,3),(9,3),(3,9),(9,9)): s.box(x,2,z,x,8,z,'purpur_pillar'); s.put(x,7,z,'sea_lantern')
    s.put(6,2,6,'chest'); s.save('loot_vault')
if __name__=='__main__': generate()
