#!/usr/bin/env python3
"""Read every saved chunk back, and verify reset schedules, landmarks and schematics."""
import argparse,gzip,io,json,re,struct,zlib
from pathlib import Path
import nbtlib as n
import numpy as np
from world_io import DATA_VERSION

def chunks(world):
    for path in sorted((world/'dimensions/minecraft/overworld/region').glob('*.mca')):
        data=path.read_bytes()
        for i in range(1024):
            off=int.from_bytes(data[i*4:i*4+3],'big');sectors=data[i*4+3]
            if not off:continue
            start=off*4096;length=int.from_bytes(data[start:start+4],'big');assert length<sectors*4096
            assert data[start+4]==2
            yield n.File.parse(io.BytesIO(zlib.decompress(data[start+5:start+4+length])))
def unpack(data,size,bits):
    longs=np.asarray(data,dtype=np.int64).view(np.uint64);per=64//bits;ix=np.arange(size);return ((longs[ix//per]>>((ix%per)*bits).astype(np.uint64))&((1<<bits)-1)).astype(np.uint16)
def read_chunk(c):
    a=np.zeros((384,16,16),dtype=np.uint16);palette=['minecraft:air'];lookup={palette[0]:0}
    for sec in c['sections']:
        states=sec['block_states'];mapping=[]
        for state in states['palette']:
            name=str(state['Name']);props=state.get('Properties',{});name+=('['+','.join(k+'='+str(v) for k,v in props.items())+']') if props else ''
            if name not in lookup:lookup[name]=len(palette);palette.append(name)
            mapping.append(lookup[name])
        bits=max(4,(len(mapping)-1).bit_length());ids=unpack(states['data'],4096,bits) if 'data' in states else np.zeros(4096,dtype=np.uint16)
        assert ids.max()<len(mapping)
        y=(int(sec['Y'])+4)*16;a[y:y+16]=np.array(mapping,dtype=np.uint16)[ids].reshape(16,16,16)
    return a,palette

def validate(base):
    world=base/'saves/Unstable_SMP_Simulator';pack=base/'unstable_sim_26_2';f=pack/'data/unstable_sim/function';m=json.loads((pack/'map_manifest.json').read_text())
    level=n.load(world/'level.dat');assert int(level['Data']['DataVersion'])==4903
    gen=n.load(world/'data/minecraft/world_gen_settings.dat');assert 'minecraft:overworld' in gen['data']['dimensions']
    assert list(level['Data']['spawn']['pos'])==[0,176,0]
    count=0;chests=0;probes={};non_air=0;water=0;global_palette={s:i for i,s in enumerate(m["palette"])}
    samples=[(0,174,0),(-12,45,16),(100,86,0),(0,44,173),(0,112,-15),(-195,75,-110),(176,67,-15),(28,74,10)]
    for c in chunks(world):
        assert int(c['DataVersion'])==DATA_VERSION;assert str(c['Status'])=='minecraft:full';count+=1
        a,p=read_chunk(c);non_air+=int(np.count_nonzero(a));water+=sum(int(np.count_nonzero(a==i)) for i,s in enumerate(p) if s.startswith('minecraft:water'))
        cx,cz=int(c['xPos']),int(c['zPos'])
        restored=np.full((272,16,16),65535,dtype=np.uint16)
        for job in (f/'build').glob(f'c{cx}_{cz}_*'):
            for step in job.glob('step_*.mcfunction'):
                for line in step.read_text().splitlines():
                    parts=line.split()
                    if not parts or parts[0] not in {'fill','setblock'}:continue
                    x1,y1,z1=map(int,parts[1:4]);x2,y2,z2=map(int,parts[4:7]) if parts[0]=='fill' else(x1,y1,z1)
                    state=parts[7] if parts[0]=='fill' else parts[4]
                    assert x1//16==x2//16==cx and z1//16==z2//16==cz
                    restored[y1+64:y2+65,z1%16:z2%16+1,x1%16:x2%16+1]=global_palette[state]
        lut=np.array([global_palette.get(s,65535) for s in p],dtype=np.uint16)
        assert np.array_equal(restored,lut[a[:272]]),('Reset mismatch',cx,cz)
        for pos in samples:
            x,y,z=pos
            if(x//16,z//16)==(int(c['xPos']),int(c['zPos'])):probes[pos]=p[int(a[y+64,z%16,x%16])]
        for be in c['block_entities']:
            if str(be['id'])=='minecraft:chest':
                chests+=1;assert be['Items']
                for item in be['Items']:
                    assert 'count' in item and 'Count' not in item and 'tag' not in item
    assert count==1024,count;assert chests==len(m['chests'])==20
    assert non_air>30_000_000 and water>4_000_000
    for pos,expect in [((0,174,0),'glass'),((-12,45,16),'chest'),((100,86,0),'obsidian'),((0,44,173),'netherrack'),((0,112,-15),'soul_lantern'),((-195,75,-110),'ice'),((176,67,-15),'beacon'),((28,74,10),'sticky_piston')]:
        assert expect in probes[pos],(pos,probes[pos],expect)
    paths={p.relative_to(f).with_suffix('').as_posix():p for p in f.rglob('*.mcfunction')};assert len(paths)>10000
    maxcmd=0;total_fills=0;all_references=set()
    for name,path in paths.items():
        lines=[s for s in path.read_text().splitlines() if s and not s.startswith('#')];assert len(lines)<8000,(name,len(lines));maxcmd=max(maxcmd,len(lines))
        if '/step_' in name:
            assert len(lines)<=64,(name,len(lines));volume=0
            for line in lines:
                if line.startswith('fill '):
                    v=list(map(int,line.split()[1:7]));amount=(v[3]-v[0]+1)*(v[4]-v[1]+1)*(v[5]-v[2]+1);assert 0<amount<=4096;volume+=amount;total_fills+=1
                elif line.startswith('setblock '):volume+=1
            assert volume<=8192,(name,volume)
            assert lines[-1].startswith('schedule function ')
        for target in re.findall(r'(?:function )unstable_sim:([a-z0-9_/-]+)',path.read_text()):
            assert target in paths,(name,target);all_references.add(target)
        if any(k in line for line in lines for k in ['carpet ','herobot ']):raise AssertionError('Forbidden bot dependency')
    for i in range(1,7):assert f'build_sector_{i}' in paths
    assert len(list(f.glob('build/*/load.mcfunction')))==1040
    for item in paths.values():
        if item.name=='load.mcfunction' and '/build/' in str(item):assert 'forceload add' in item.read_text()
    schem=base/'exports/Unstable_SMP_Full_Map.schem'
    if schem.exists():
        s=n.load(schem)['Schematic'];assert int(s['Version'])==3;assert int(s['DataVersion'])==4903
        assert(int(s['Width']),int(s['Height']),int(s['Length']))==(512,272,512)
        # All palette entries currently fit one-byte varints; validate complete block data length.
        assert len(s['Blocks']['Palette'])<128
        assert len(s['Blocks']['Data'])==512*272*512
        assert len(s['Blocks']['BlockEntities'])==24
    result={'chunks':count,'stocked_chests':chests,'non_air_blocks':non_air,'water_blocks':water,'function_files':len(paths),'largest_function_commands':maxcmd,'reset_fill_commands':total_fills,'landmark_probes':{str(k):v for k,v in probes.items()},'status':'static validation passed'}
    (base/'exports/static-verification.json').write_text(json.dumps(result,indent=2)+'\n');print(json.dumps(result,indent=2));return result
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--output',type=Path,default=Path.cwd());a=p.parse_args();validate(a.output)
