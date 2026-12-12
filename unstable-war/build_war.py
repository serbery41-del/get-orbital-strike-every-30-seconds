#!/usr/bin/env python3
"""Build the native Java 26.2 Spoke vs Clown war world from a real kit ZIP."""
import argparse,json,shutil,tempfile,zipfile,sys
from pathlib import Path
import nbtlib as n
from war_model import WarMap,DESTINATIONS
import world_io
from war_pack import build,sign_nbt
from import_kits_from_zip import run

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--kits',required=True,type=Path);p.add_argument('--output',type=Path,default=Path(__file__).parent);p.add_argument('--overwrite',action='store_true');a=p.parse_args()
    base=a.output.resolve();world=base/'saves/Spoke_vs_Clown_War';pack=base/'unstable_war_26_2';exports=base/'exports';exports.mkdir(parents=True,exist_ok=True)
    if world.exists() and not a.overwrite:raise SystemExit('Refusing to replace generated save without --overwrite. Back up any played save.')
    for target in [world,pack,base/'imported']:
        if target.exists():shutil.rmtree(target)
    kits,report=run(a.kits,base/'imported',pack)
    if report['rejected']:raise SystemExit('Some matching kits rejected: inspect imported/import-report.json; no guessed fallback kits.')
    with tempfile.TemporaryDirectory(prefix='war-model-') as temp:
        model=WarMap(temp).build();world_io.sign_nbt=sign_nbt
        print('WRITING NATIVE 26.2 WORLD',flush=True);world_io.world(model,world)
        level=n.load(world/'level.dat');level['Data']['LevelName']=n.String('Spoke vs Clown War');level['Data']['spawn']['pos']=n.IntArray([0,180,0]);level['Data']['DataPacks']['Enabled']=n.List[n.String](['vanilla','file/unstable_war_26_2']);level.save()
        # Beyond the border, a plains-like solid continuation rather than legacy ocean.
        gen=n.load(world/'data/minecraft/world_gen_settings.dat');settings=gen['data']['dimensions']['minecraft:overworld']['generator']['settings'];settings['biome']=n.String('minecraft:plains');settings['layers']=world_io.tag([{'block':'minecraft:bedrock','height':1},{'block':'minecraft:deepslate','height':128},{'block':'minecraft:polished_blackstone_bricks','height':1}]);gen.save()
        manifest=build(model,pack,kits);shutil.copytree(pack,world/'datapacks/unstable_war_26_2')
        print('EXPORTING SCHEMATIC',flush=True);world_io.schematic(model,exports/'Spoke_vs_Clown_War.schem')
        render(model,exports/'war-overview.png')
        # Offline safe clearance proofs at every named landing, checked against actual voxel array.
        for name,(x,y,z,*_) in DESTINATIONS.items():
            assert model.palette[int(model.a[y-1+64,z+256,x+256])]!='minecraft:air',name
            assert all(int(model.a[yy+64,z+256,x+256])==0 for yy in range(y,y+3)),name
    here=Path(__file__).parent
    shutil.copy2(here/'README.md',world/'README-FIRST.txt')
    from validate_war import validate
    validate(base,a.kits)
    target=exports/'Spoke_vs_Clown_War_26.2.zip'
    with zipfile.ZipFile(target,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
        for folder,prefix in [(world,'Spoke_vs_Clown_War'),(base/'imported/vexbot_kits','vexbot_kits')]:
            for file in folder.rglob('*'):
                if file.is_file():z.write(file,Path(prefix)/file.relative_to(folder))
        for name in ['import-report.json','kit-catalogue.json']:z.write(base/'imported'/name,Path('Reports')/name)
        z.write(exports/'static-verification.json','Reports/static-verification.json')
        for folder in [here,here.parent/'unstable-smp-simulator']:
            for f in folder.glob('*.py'):z.write(f,Path('Toolkit')/folder.name/f.name)
        for f in here.glob('*.md'):z.write(f,Path('Toolkit/unstable-war')/f.name)
        z.write(here/'requirements.txt','Toolkit/unstable-war/requirements.txt')
        z.write(a.kits,'Toolkit/KIts.zip')
        for f in exports.glob('*'):
            if f.suffix in ['.png','.schem']:z.write(f,Path('Toolkit/exports')/f.name)
    print('READY',target,target.stat().st_size,'bytes',manifest['reset'],flush=True)

def render(model,path):
    import numpy as np
    from PIL import Image,ImageDraw,ImageFont
    a=np.asarray(model.a[:224]);height=223-np.argmax((a!=0)[::-1],axis=0);z,x=np.indices((512,512));codes=a[height,z,x]
    colors=[]
    for state in model.palette:
        c=(65,70,77)
        for key,col in [('air',(20,24,33)),('prismarine',(27,104,108)),('crimson',(136,38,57)),('obsidian',(42,27,63)),('crying',(107,57,147)),('lantern',(160,228,218)),('water',(28,78,142)),('cobweb',(210,212,225)),('reinforced',(95,113,120)),('gold',(239,194,60)),('blackstone',(43,44,53)),('tuff',(91,99,91))]:
            if key in state:c=col
        colors.append(c)
    image=Image.fromarray(np.asarray(colors,dtype=np.uint8)[codes]).resize((1024,1024))
    canvas=Image.new('RGB',(1080,1150),(15,19,28));canvas.paste(image,(28,90));draw=ImageDraw.Draw(canvas)
    font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf',25)
    draw.text((28,22),'SPOKE vs CLOWN — WAR THEATER',font=font,fill='white')
    for x,z,label in [(-154,-64,'SPOKE RIDGE'),(154,64,'CLOWN BASTION'),(0,-145,'CONTESTED FRONT')]:
        draw.text((28+(x+256)*2-100,90+(z+256)*2),label,font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf',17),fill=(235,235,245),stroke_width=2,stroke_fill=(0,0,0))
    draw.text((28,1092),'512 x 512 | Lobby above center at Y180 | Original generated geometry',fill='white')
    canvas.save(path)
if __name__=='__main__':main()
