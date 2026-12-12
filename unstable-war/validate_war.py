#!/usr/bin/env python3
"""Independent save, reset, item and coordinate consistency tests."""
import argparse,json,re,zipfile,hashlib,sys,tempfile
from pathlib import Path
import numpy as np
import nbtlib as n
from war_model import DESTINATIONS,CONTROLS
from validate_world import chunks,read_chunk
from import_kits_from_zip import run,spec

def validate(base,source=None):
    pack=base/'unstable_war_26_2';world=base/'saves/Spoke_vs_Clown_War'
    if not pack.exists():pack=world/'datapacks/unstable_war_26_2'
    root=pack/'data/unstable_war/function';manifest=json.loads((pack/'war-manifest.json').read_text())
    paths={f.relative_to(root).with_suffix('').as_posix():f for f in root.rglob('*.mcfunction')}
    largest=0;steps=0
    for name,file in paths.items():
        text=file.read_text();lines=[s for s in text.splitlines() if s and not s.startswith('#')];largest=max(largest,len(lines));assert len(lines)<8000,(name,len(lines))
        for ref in re.findall(r'function unstable_war:([a-z0-9_/-]+)',text):assert ref in paths,(name,ref)
        assert not any(x in text for x in ['vexbot ai ','vexbot kit ','carpet ','herobot ']),name
        if '/step_' in name:
            steps+=1;assert len(lines)<=48;volume=0
            for line in lines:
                p=line.split()
                if p[0]=='fill':
                    a=list(map(int,p[1:7]));amount=(a[3]-a[0]+1)*(a[4]-a[1]+1)*(a[5]-a[2]+1);assert 0<amount<=4096;volume+=amount;assert a[1]>=-64 and a[4]<=159
                elif p[0]=='setblock':volume+=1;assert -64<=int(p[2])<=159
            assert volume<=8192;assert lines[-1].startswith('schedule function ')
    assert steps==manifest['reset']['batches']
    global_ids={s:i for i,s in enumerate(manifest['palette'])};found={};count=0;non_air=0;signs=0
    for chunk in chunks(world):
        count+=1;a,palette=read_chunk(chunk);cx,cz=int(chunk['xPos']),int(chunk['zPos']);non_air+=int(np.count_nonzero(a))
        out=np.full((224,16,16),65535,np.uint16)
        for file in (root/f'build/c{cx}_{cz}').glob('step_*.mcfunction'):
            for line in file.read_text().splitlines():
                p=line.split()
                if p[0] not in ['fill','setblock']:continue
                x1,y1,z1=map(int,p[1:4]);x2,y2,z2=map(int,p[4:7]) if p[0]=='fill' else(x1,y1,z1);state=p[7] if p[0]=='fill' else p[4]
                assert x1//16==x2//16==cx and z1//16==z2//16==cz
                out[y1+64:y2+65,z1%16:z2%16+1,x1%16:x2%16+1]=global_ids[state]
        lut=np.array([global_ids.get(s,65535) for s in palette],np.uint16)
        assert np.array_equal(out,lut[a[:224]]),('Lossy reset',cx,cz)
        for name,(x,y,z,*_) in DESTINATIONS.items():
            if x//16==cx and z//16==cz:
                assert palette[int(a[y-1+64,z%16,x%16])] not in ['minecraft:air','minecraft:water[level=0]'],name
                assert all(palette[int(a[yy+64,z%16,x%16])]=='minecraft:air' for yy in range(y,y+3)),name
                found[name]=True
        for be in chunk['block_entities']:
            if be['id']=='minecraft:sign':
                signs+=1;mode=int(str(be['front_text']['messages'][0]['click_event']['command']).split()[-1]);assert 1<=mode<=9
    assert count==1024 and non_air>30_000_000 and len(found)==len(DESTINATIONS)
    assert signs==11
    level=n.load(world/'level.dat');assert int(level['Data']['DataVersion'])==4903;assert list(level['Data']['spawn']['pos'])==[0,180,0]
    assert list(level['Data']['DataPacks']['Enabled'])==['vanilla','file/unstable_war_26_2']
    assert 'minecraft:overworld' in n.load(world/'data/minecraft/world_gen_settings.dat')['data']['dimensions']
    if source:
        with tempfile.TemporaryDirectory() as t:
            kits,report=run(source,Path(t)/'imported',Path(t)/'pack');assert not report['rejected'] and not report['missing_priority']
            for kit in kits.values():
                actual=paths['kits/'+kit['slug']].read_text();expected=(Path(t)/'pack/data/unstable_war/function/kits'/f'{kit["slug"]}.mcfunction').read_text();assert actual==expected,kit['name']
            assert len(kits)==161
    schem=base/'exports/Spoke_vs_Clown_War.schem'
    if not schem.exists():schem=base/'Toolkit/exports/Spoke_vs_Clown_War.schem'
    if schem.exists():
        data=n.load(schem)['Schematic'];assert int(data['Version'])==3 and int(data['DataVersion'])==4903
        assert (int(data['Width']),int(data['Height']),int(data['Length']))==(512,272,512)
    result={'status':'passed','minecraft':'26.2','chunks':count,'non_air_blocks':non_air,'exact_reset_voxels':1024*224*256,'lobby_excluded':True,'safe_destinations':list(found),'control_signs':signs,'kits_from_archive':manifest['kits'],'functions':len(paths),'largest_function_commands':largest,'reset_batches':steps}
    (base/'exports').mkdir(exist_ok=True);(base/'exports/static-verification.json').write_text(json.dumps(result,indent=2)+'\n');print(json.dumps(result,indent=2));return result
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--output',type=Path,default=Path(__file__).parent);p.add_argument('--kits',type=Path);a=p.parse_args();validate(a.output,a.kits)
