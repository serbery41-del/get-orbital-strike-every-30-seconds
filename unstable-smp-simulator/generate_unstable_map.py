#!/usr/bin/env python3
"""Create the complete 26.2 world, bounded reset datapack, Sponge schematic and install ZIP.
python generate_unstable_map.py --output .
No Minecraft, WorldEdit, VexBot or network access is required for generation.
"""
import argparse,json,shutil,tempfile,zipfile
from pathlib import Path
from map_model import Map
from world_io import world,schematic
from datapack import build

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--output',type=Path,default=Path.cwd());p.add_argument('--overwrite',action='store_true',help='Replace only the explicitly named generated world/output files. Back up played worlds first.');p.add_argument('--skip-schematic',action='store_true');p.add_argument('--skip-zip',action='store_true');a=p.parse_args()
    base=a.output.resolve();save=base/'saves/Unstable_SMP_Simulator';pack=base/'unstable_sim_26_2';exports=base/'exports';exports.mkdir(parents=True,exist_ok=True)
    if save.exists() and not a.overwrite:raise SystemExit(f'Refusing to overwrite {save}; use a fresh --output or --overwrite after backing up.')
    for target in (save,pack):
        if target.exists():shutil.rmtree(target)
    with tempfile.TemporaryDirectory(prefix='unstable-map-') as scratch:
        print('Building all terrain and six landmarks...',flush=True);model=Map(scratch).build()
        print('Writing 1024 Anvil chunks...',flush=True);world(model,save)
        print('Building scheduled reset functions...',flush=True);manifest=build(model,pack);shutil.copytree(pack,save/'datapacks/unstable_sim_26_2')
        if not a.skip_schematic:
            print('Exporting full Sponge v3 schematic...',flush=True);schematic(model,exports/'Unstable_SMP_Full_Map.schem')
        try:
            from preview import render
            render(model,exports/'map-overview.png')
        except ImportError:print('Pillow unavailable: optional map preview skipped.')
        print('Block types:',len(model.palette),'chests:',len(model.chests),'reset batches:',manifest['reset']['batches'],flush=True)
    here=Path(__file__).resolve().parent
    shutil.copy2(here/'README.md',save/'README-FIRST.txt')
    if not a.skip_zip:
        target=exports/'Unstable_SMP_Simulator_26.2.zip'
        with zipfile.ZipFile(target,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
            for path in sorted(save.rglob('*')):
                if path.is_file():z.write(path,Path('Unstable_SMP_Simulator')/path.relative_to(save))
            for path in here.glob('*.py'):z.write(path,Path('Toolkit')/path.name)
            for name in ['README.md','VERIFICATION.md','requirements.txt','version-26.2.json']:
                if(here/name).exists():z.write(here/name,Path('Toolkit')/name)
            for path in exports.iterdir():
                if path.suffix in {'.schem','.png'}:z.write(path,Path('Toolkit/exports')/path.name)
        print('ZIP:',target,round(target.stat().st_size/1048576,2),'MiB',flush=True)
    print('WORLD_READY:',save,flush=True)
if __name__=='__main__':main()
