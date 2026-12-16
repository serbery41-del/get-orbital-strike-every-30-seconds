#!/usr/bin/env python3
"""Generate original, tiny sample packages; never reads the required external bundle."""
from pathlib import Path
import struct,gzip,zipfile
ROOT=Path(__file__).resolve().parents[1]
def utf(s):
    b=s.encode();return struct.pack('>H',len(b))+b
def tag(t,n,p):return bytes([t])+utf(n)+p
def integer(n):return struct.pack('>i',n)
def compound(n,*parts):return tag(10,n,b''.join(parts)+b'\0')
def schematic():
    w,h,l=17,9,17
    palette=['minecraft:air','minecraft:end_stone_bricks','minecraft:purpur_block','minecraft:obsidian','minecraft:sea_lantern','minecraft:purpur_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]']
    blocks=bytearray(w*h*l)
    def setb(x,y,z,b):blocks[(y*l+z)*w+x]=b
    for z in range(l):
        for x in range(w):
            setb(x,0,z,1 if (x+z)%4 else 2)
            if x in [0,16] or z in [0,16]:
                if not(z==0 and 7<=x<=9):
                    for y in range(1,3):setb(x,y,z,2)
    for x in [2,14]:
        for z in [2,14]:
            for y in range(1,7):setb(x,y,z,3 if y<6 else 4)
    for x in range(6,11):
        for z in range(6,11):setb(x,6,z,2)
    setb(8,1,3,5)
    root=compound('',compound('Schematic',tag(3,'Version',integer(3)),tag(3,'DataVersion',integer(4671)),tag(2,'Width',struct.pack('>h',w)),tag(2,'Height',struct.pack('>h',h)),tag(2,'Length',struct.pack('>h',l)),tag(11,'Offset',integer(3)+integer(0)*3),compound('Blocks',compound('Palette',*[tag(3,s,integer(i)) for i,s in enumerate(palette)]),tag(7,'Data',integer(len(blocks))+blocks),tag(9,'BlockEntities',b'\x0a'+integer(0))),tag(9,'Entities',b'\x0a'+integer(0))))
    return gzip.compress(root,mtime=0)
def make(defended):
    name='void-citadel' if defended else 'training-court'
    manifest=f'''schema: 1
id: {name}
name: {'Void Citadel' if defended else 'Training Court'}
author: Arena Original Examples
version: '1.0.0'
description: Original small End-themed court with four pillars and an elevated lookout.
category: {'Encounter' if defended else 'Decorative'}
minecraft-versions: ['1.21.11']
structure: structures/citadel.schem
dimensions: [17, 9, 17]
rotations: [0, 90, 180, 270]
mirroring: false
dimension: ANY
entry: [8, 1, 2]
spectator: [8, 7, 8]
recommended-players: 2
difficulty: normal
reset-cooldown-seconds: 30
'''
    files={'map.yml':manifest.encode(),'structures/citadel.schem':schematic(),'README.txt':b'Original example. Requires the separately supplied external bundle prerequisite. Not a replacement for all maps in one.zip. Coordinates use minimum-corner origin. No block entities. Defenders require Citizens.\n'}
    if defended:
        files['defenders.yml']=b'''defenders:
  - type: melee
    position: [5, 1, 8]
    difficulty: normal
    health: 20
    detection: 16
    leash: 24
    weapon: IRON_SWORD
    armor: IRON_CHESTPLATE
    wave: 1
  - type: archer
    position: [11, 1, 8]
    difficulty: easy
    health: 20
    detection: 16
    leash: 24
    weapon: BOW
    armor: CHAINMAIL_CHESTPLATE
    wave: 1
  - type: captain
    position: [8, 1, 12]
    difficulty: hard
    health: 40
    detection: 20
    leash: 24
    weapon: DIAMOND_SWORD
    armor: DIAMOND_CHESTPLATE
    wave: 2
'''
        files['loot.yml']=b'''rewards:
  - material: EMERALD
    min: 2
    max: 5
    weight: 8
  - material: DIAMOND
    min: 1
    max: 2
    weight: 2
'''
    target=ROOT/'examples'/f'{name}.zip';target.parent.mkdir(exist_ok=True)
    with zipfile.ZipFile(target,'w',compression=zipfile.ZIP_DEFLATED) as z:
        for path,data in sorted(files.items()):
            info=zipfile.ZipInfo(path,(2026,1,1,0,0,0));info.compress_type=zipfile.ZIP_DEFLATED;info.external_attr=0o100644<<16;z.writestr(info,data)
    print(target)
if __name__=='__main__':make(False);make(True)
