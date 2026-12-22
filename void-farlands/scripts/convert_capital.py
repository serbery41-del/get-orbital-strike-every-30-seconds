#!/usr/bin/env python3
"""Offline converter for the user-supplied Null Capital v7 Litematic.
Requires numpy ONLY for conversion, never for builds or runtime. Keeps memory bounded:
streams NBT, memory-maps packed longs, decodes one 16x384x16 chunk with a cave halo.
Usage: python convert_capital.py [original.litematic]
"""
import gzip,struct,json,hashlib,tempfile,shutil,sys,math
from pathlib import Path
from capital_rules import is_redstone
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'src/main/resources/assets/voidfarlands/capital'
SOURCE=Path(sys.argv[1]) if len(sys.argv)>1 else ROOT/'structures/capital/original.litematic'
MINX,MINZ=19453,299451

def metadata(f):
    def n(fmt):return struct.unpack('>'+fmt,f.read(struct.calcsize('>'+fmt)))[0]
    def s():return f.read(n('H')).decode()
    def v(t):
        if t in (1,2,3,4,5,6):return n({1:'b',2:'h',3:'i',4:'q',5:'f',6:'d'}[t])
        if t==8:return s()
        if t in (7,11,12):
            length=n('i');offset=f.tell();f.seek(length*{7:1,11:4,12:8}[t],1)
            return dict(length=length,offset=offset)
        if t==9:
            child=n('B');return [v(child) for _ in range(n('i'))]
        if t==10:
            r={}
            while True:
                child=n('B')
                if not child:return r
                key=s();r[key]=v(child)
        raise ValueError(t)
    assert n('B')==10;s();return v(10)

def themed(entry):
    name=entry['Name'].removeprefix('minecraft:');p=entry.get('Properties',{}).copy();new=name
    if is_redstone(name):return {'Name':entry['Name'],**({'Properties':p} if p else {})}
    terrain={'stone','andesite','granite','diorite','tuff','calcite','dripstone_block','dirt','grass_block','coarse_dirt','rooted_dirt','dirt_path','mud','clay','gravel','sand','sandstone','smooth_red_sandstone','podzol','moss_block','pale_moss_block','snow_block','powder_snow','soul_sand','netherrack','magma_block','raw_copper_block','raw_gold_block','raw_iron_block','gold_block','copper_block','redstone_block','lapis_block'}
    hazards={'water','lava','bubble_column','fire','end_portal','end_portal_frame','tnt','spawner','trial_spawner','vault','dispenser','dropper','hopper','piston','sticky_piston','piston_head','observer','comparator','repeater','redstone_wire','tripwire','tripwire_hook','powered_rail','rail','lever','target','note_block','bee_nest','infested_stone','infested_deepslate','infested_stone_bricks'}
    foliage={'azalea','flowering_azalea','short_grass','tall_grass','large_fern','bush','dead_bush','sugar_cane','bamboo','cave_vines','cave_vines_plant','vine','hanging_roots','mangrove_roots','muddy_mangrove_roots','kelp','kelp_plant','seagrass','tall_seagrass','big_dripleaf','big_dripleaf_stem','small_dripleaf','pointed_dripstone','sea_pickle','lilac','peony','pitcher_plant','spore_blossom','leaf_litter','moss_carpet','pale_moss_carpet','firefly_bush','cactus','cactus_flower','pumpkin','brown_mushroom','red_mushroom'}
    if name in {'air','cave_air','void_air'}:new='air'
    elif name in terrain:new='end_stone'
    elif name=='deepslate':new='blackstone'
    elif name.endswith('_ore'):new='amethyst_block' if 'diamond' in name or 'emerald' in name or 'lapis' in name else 'purpur_block'
    elif name in hazards:new='air' if name in {'water','bubble_column','fire','end_portal','redstone_wire','tripwire','rail','powered_rail','lever','repeater','comparator'} else ('purple_stained_glass' if name=='lava' else 'chiseled_polished_blackstone')
    elif name in foliage or name.startswith('potted_') or name in {'poppy','dandelion','cornflower','azure_bluet','oxeye_daisy','torchflower'}:new='air'
    elif name.endswith('_leaves'):new='purple_stained_glass'
    elif name.endswith(('_log','_wood','_hyphae')) or name in {'bone_block','basalt','polished_basalt','smooth_basalt'}:new='purpur_pillar'
    elif name.endswith('_fence'):new='nether_brick_fence'
    elif name.endswith('_fence_gate'):new='dark_oak_fence_gate'
    elif name.endswith('_door'):new='iron_door'
    elif name.endswith('_trapdoor'):new='iron_trapdoor'
    elif name.endswith('_planks') or name=='bamboo_mosaic':new='purpur_block'
    elif name.endswith(('_stairs','_slab')):
        new=('purpur' if any(w in name for w in ('oak','birch','spruce','jungle','bamboo','mangrove','copper','granite','diorite','sandstone','resin')) else 'end_stone_brick')+('_stairs' if name.endswith('_stairs') else '_slab')
    elif name.endswith('_wall') and not name.endswith(('wall_sign','wall_banner')):new='end_stone_brick_wall'
    elif name.endswith(('_bricks','_tiles')) or name in {'bricks','cobblestone','blackstone','polished_tuff','polished_diorite','smooth_stone','polished_deepslate','cobbled_deepslate'}:new='polished_blackstone_bricks' if any(w in name for w in ('deepslate','blackstone','nether')) else 'end_stone_bricks'
    elif name.endswith(('_concrete','_concrete_powder','_terracotta','_wool')):new='purple_concrete' if any(w in name for w in ('black','gray','cyan','blue')) else 'purpur_block'
    elif name.endswith('_stained_glass'):new='purple_stained_glass'
    elif name.endswith('_stained_glass_pane'):new='purple_stained_glass_pane'
    elif name.endswith(('_sign','_hanging_sign','_banner','_shelf','_bed')) or name in {'barrel','decorated_pot','lectern','brewing_stand','blast_furnace','chiseled_bookshelf','composter'}:new='purpur_block'
    elif name=='chest':new='purpur_block' # Purpose-built dungeons, not 2,278 unchecked inventory dumps.
    elif name.endswith(('_button','_pressure_plate')):new='air'
    elif name.endswith('_candle') or name=='candle':new='end_rod'
    elif name in {'lantern','soul_lantern','torch','wall_torch','redstone_wall_torch','redstone_lamp','glowstone','shroomlight','ochre_froglight','verdant_froglight','waxed_copper_bulb','waxed_exposed_copper_bulb','waxed_weathered_copper_bulb','waxed_oxidized_copper_bulb'}:new='sea_lantern'
    elif 'copper' in name and not name.endswith(('_door','_trapdoor')):new='purpur_block'
    if new!=name:
        if new.endswith('_stairs') and name.endswith('_stairs'):p={k:v for k,v in p.items() if k in {'facing','half','shape'}}
        elif new.endswith('_slab') and name.endswith('_slab'):p={k:v for k,v in p.items() if k=='type'}
        elif new.endswith('_wall') and name.endswith('_wall'):p={k:v for k,v in p.items() if k in {'east','west','north','south','up'}}
        elif new.endswith('_fence') or new.endswith('_fence_gate') or new.endswith('_door') or new.endswith('_trapdoor'):p={k:v for k,v in p.items() if k!='waterlogged'}
        elif new=='purpur_pillar':p={'axis':p.get('axis','y')}
        else:p={}
    if 'waterlogged' in p:p['waterlogged']='false'
    if new=='iron_door':p['open']='true'
    if 'powered' in p:p['powered']='false'
    return {'Name':'minecraft:'+new,**({'Properties':p} if p else {})}

def convert(raw):
    import numpy as np
    with open(raw,'rb') as f:doc=metadata(f)
    assert doc['Version']==7 and len(doc['Regions'])==1
    r=next(iter(doc['Regions'].values()));X,Y,Z=(abs(r['Size'][k]) for k in ('x','y','z'));assert (X,Y,Z)==(1094,384,1098)
    sourcepal=r['BlockStatePalette'];bits=max(2,math.ceil(math.log2(len(sourcepal))));assert bits==12
    words=np.memmap(raw,dtype='>u8',mode='r',offset=r['BlockStates']['offset'],shape=(r['BlockStates']['length'],))
    palette=[{'Name':'minecraft:air'}];lookup={json.dumps(palette[0],sort_keys=True):0}
    def code(entry):
        key=json.dumps(entry,sort_keys=True)
        if key not in lookup:lookup[key]=len(palette);palette.append(entry)
        return lookup[key]
    def block(name,**props):return code({'Name':'minecraft:'+name,**({'Properties':props} if props else {})})
    mapping=np.array([code(themed(e)) for e in sourcepal],dtype=np.uint16)
    air=block('air');end=block('end_stone');bricks=block('end_stone_bricks');purpur=block('purpur_block');obsidian=block('obsidian');lamp=block('sea_lantern');dark=block('polished_blackstone_bricks');chest=block('chest',facing='north',type='single',waterlogged='false');ladder=block('ladder',facing='east',waterlogged='false')
    protected_codes=np.array([is_redstone(e['Name']) for e in palette],dtype=bool)
    # Overlay-generated palette entries were added above; original machinery is restored LAST.
    yy=np.arange(Y,dtype=np.uint64)[:,None,None]
    def decode(xs,zs):
        valid=(xs[None,:]>=0)&(xs[None,:]<X)&(zs[:,None]>=0)&(zs[:,None]<Z)
        idx=(yy*Z+np.clip(zs,0,Z-1)[None,:,None].astype(np.uint64))*X+np.clip(xs,0,X-1)[None,None,:].astype(np.uint64)
        bit=idx*bits;w=bit//64;shift=bit%64
        value=(words[w]>>shift)|np.where(shift>64-bits,words[np.minimum(w+1,len(words)-1)]<<((64-shift)%64),0)
        result=mapping[value&((1<<bits)-1)];result[:,~valid]=air
        return result
    OUT.mkdir(parents=True,exist_ok=True)
    rooms=[(x,z) for z in range(64,1025,160) for x in range(64,1025,160)]
    stats={};hashes={};count=0;height_probe=None;redstone_before={};redstone_after={};redstone_probes=[]
    for cz in range(MINZ>>4,(MINZ+Z-1>>4)+1):
      for cx in range(MINX>>4,(MINX+X-1>>4)+1):
        sx=(cx<<4)-MINX;sz=(cz<<4)-MINZ
        halo=decode(np.arange(sx-1,sx+17),np.arange(sz-1,sz+17));a=halo[:,1:-1,1:-1].copy()
        original=a.copy();protected=protected_codes[original]
        # Dress existing natural cave walls. Halo prevents seams on chunk boundaries.
        empty=halo==air;near=empty[:,1:-1,:-2]|empty[:,1:-1,2:]|empty[:,:-2,1:-1]|empty[:,2:,1:-1]
        near[1:]|=empty[:-1,1:-1,1:-1];near[:-1]|=empty[1:,1:-1,1:-1]
        cave=(a==end)&near&(np.arange(Y)[:,None,None]<118);a[cave]=bricks
        def box(x1,y1,z1,x2,y2,z2,b):
            loX=max(x1,sx,0);hiX=min(x2,sx+15,X-1);loZ=max(z1,sz,0);hiZ=min(z2,sz+15,Z-1)
            if loX<=hiX and loZ<=hiZ:a[y1:y2+1,loZ-sz:hiZ-sz+1,loX-sx:hiX-sx+1]=b
        # Lit connected grid of dungeon corridors, with a solid shell through open caves.
        for c in range(64,1025,160):
            box(62,40,c-2,1026,45,c+2,dark);box(62,41,c-1,1026,44,c+1,air);box(62,40,c-1,1026,40,c+1,purpur)
            box(c-2,40,62,c+2,45,1026,dark);box(c-1,41,62,c+1,44,1026,air);box(c-1,40,62,c+1,40,1026,purpur)
            for t in range(80,1025,16):
                box(t,45,c,t,45,c,lamp);box(c,45,t,c,45,t,lamp)
        # 49 chambers, varied floor patterns/columns; one finite PvP chest per room.
        for i,(x,z) in enumerate(rooms):
            box(x-6,39,z-6,x+6,47,z+6,bricks);box(x-5,40,z-5,x+5,46,z+5,air)
            box(x-5,39,z-5,x+5,39,z+5,obsidian);box(x-3,39,z-3,x+3,39,z+3,purpur)
            box(x-1,40,z-6,x+1,43,z+6,air);box(x-6,40,z-1,x+6,43,z+1,air)
            # Doorways keep the corridor's floor at Y=40, with one-block step into rooms.
            for dx,dz in [(-4,-4),(4,-4),(-4,4),(4,4)]:
                box(x+dx,40,z+dz,x+dx,45,z+dz,dark if i%2 else purpur);box(x+dx,46,z+dz,x+dx,46,z+dz,lamp)
            box(x,40,z+4,x,40,z+4,chest)
        # South entrance: continuous ladder, solid back wall, lit top pavilion at Y=130.
        box(541,40,61,547,132,67,bricks);box(543,41,63,545,131,65,air)
        box(542,41,64,542,131,64,obsidian);box(543,41,64,543,131,64,ladder)
        box(543,41,61,545,44,67,air);box(543,129,61,545,131,67,air)
        box(540,128,60,548,128,68,obsidian);box(543,128,63,545,128,65,air)
        for x,z in [(541,61),(547,61),(541,67),(547,67)]:box(x,133,z,x,133,z,lamp)
        # Retain machinery even where new dungeon rooms/entrance/corridors intersect it.
        a[protected]=original[protected]
        for result,total in [(original,redstone_before),(a,redstone_after)]:
            values,amounts=np.unique(result[protected],return_counts=True)
            for k,v in zip(values,amounts):total[str(int(k))]=total.get(str(int(k)),0)+int(v)
        if len(redstone_probes)<32 and np.any(protected):
            py,pz,px=map(int,np.argwhere(protected)[0]);redstone_probes.append([(cx<<4)+px,py,(cz<<4)+pz,int(a[py,pz,px])])
        # FFFF is outside footprint: NEVER replace neighboring terrain with air.
        xs=np.arange(sx,sx+16);zs=np.arange(sz,sz+16)
        valid=(xs[None,:]>=0)&(xs[None,:]<X)&(zs[:,None]>=0)&(zs[:,None]<Z)
        a[:,~valid]=65535
        if height_probe is None:
            high=np.argwhere((a[351:]!=air)&(a[351:]!=65535))
            if len(high):
                hy,hz,hx=map(int,high[-1]);hy+=351
                height_probe=[(cx<<4)+hx,hy,(cz<<4)+hz,palette[int(a[hy,hz,hx])]['Name']]
        data=a.astype('>u2').tobytes();compressed=gzip.compress(data,compresslevel=6,mtime=0)
        name=f'{cx}_{cz}.bin.gz';(OUT/name).write_bytes(compressed);hashes[name]=hashlib.sha256(compressed).hexdigest()
        unique,counts=np.unique(a,return_counts=True)
        for k,v in zip(unique,counts):stats[str(int(k))]=stats.get(str(int(k)),0)+int(v)
        count+=1
      print('row',cz,'chunks',count,flush=True)
    assert redstone_before==redstone_after
    manifest=dict(redstone_counts=redstone_before,redstone_probes=redstone_probes,height_probe=height_probe,format=1,source_sha256=hashlib.sha256(SOURCE.read_bytes()).hexdigest(),source_author=doc['Metadata']['Author'],source_name=doc['Metadata']['Name'],size=[X,Y,Z],min=[MINX,0,MINZ],center=[20000,300000],chunk_count=count,palette=palette,counts=stats,sha256=hashes,dungeon_chests=[[MINX+x,40,MINZ+z+4] for x,z in rooms],entrance=[MINX+543,130,MINZ+64])
    (OUT/'manifest.json').write_text(json.dumps(manifest,separators=(',',':'))+'\n')
    print('Capital exported:',count,'chunks;',len(palette),'states; bytes:',sum(p.stat().st_size for p in OUT.iterdir()))
if __name__=='__main__':
    with tempfile.TemporaryDirectory(prefix='capital-convert-') as folder:
        raw=Path(folder)/'source.nbt'
        with gzip.open(SOURCE,'rb') as a,open(raw,'wb') as b:shutil.copyfileobj(a,b)
        convert(raw)
