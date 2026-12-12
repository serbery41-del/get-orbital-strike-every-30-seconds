"""Java 26.2 region/level.dat writer using nbtlib; Sponge v3 schematic export."""
import gzip,io,json,math,struct,time,uuid,zlib
from pathlib import Path
import numpy as np
import nbtlib as n
from map_model import MIN,SIZE,BOTTOM,TOP,HEIGHT,kit_items,stack
DATA_VERSION=4903

def tag(value):
    if isinstance(value,bool):return n.Byte(value)
    if isinstance(value,int):return n.Int(value) if -(2**31)<=value<2**31 else n.Long(value)
    if isinstance(value,float):return n.Double(value)
    if isinstance(value,str):return n.String(value)
    if isinstance(value,dict):return n.Compound({k:tag(v) for k,v in value.items()})
    if isinstance(value,list):
        if not value:return n.List[n.Compound]()
        values=[tag(v) for v in value];return n.List[type(values[0])](values)
    raise TypeError(type(value))
def parse_state(s):
    name,_,props=s.partition('[');d={'Name':n.String(name)}
    if props:d['Properties']=n.Compound({k:n.String(v) for k,v in (p.split('=') for p in props.rstrip(']').split(','))})
    return n.Compound(d)
def packed(values,bits):
    values=np.asarray(values,dtype=np.uint64).ravel();per=64//bits;size=(len(values)+per-1)//per
    result=np.zeros(size,dtype=np.uint64)
    for i in range(per):
        part=values[i::per];result[:len(part)]|=part<<np.uint64(i*bits)
    return n.LongArray(result.view(np.int64))
def binary(compound):
    b=io.BytesIO();n.File(compound).write(b);return b.getvalue()
def chest_nbt(pos,kind):
    x,y,z=pos;items=[]
    for i,item in enumerate(kit_items(kind)[:27]):
        entry=tag(item);entry['Slot']=n.Byte(i);items.append(entry)
    return n.Compound({'id':n.String('minecraft:chest'),'x':n.Int(x),'y':n.Int(y),'z':n.Int(z),'Items':n.List[n.Compound](items)})
def sign_nbt(pos,label,mode):
    x,y,z=pos
    messages=n.List[n.Compound]([tag({'text':label,'color':'gold','bold':True,'click_event':{'action':'run_command','command':f'/trigger us_menu set {mode}'}}),tag({'text':'Press button','color':'white'}),tag({'text':''}),tag({'text':''})])
    return n.Compound({'id':n.String('minecraft:sign'),'x':n.Int(x),'y':n.Int(y),'z':n.Int(z),'is_waxed':n.Byte(1),'front_text':n.Compound({'messages':messages,'has_glowing_text':n.Byte(1),'color':n.String('white')})})
def block_entities(model,cx,cz):
    result=[]
    for pos,kind in model.chests.items():
        if(pos[0]//16,pos[2]//16)==(cx,cz):result.append(chest_nbt(pos,kind))
    for pos,(label,mode) in model.signs.items():
        if(pos[0]//16,pos[2]//16)==(cx,cz):result.append(sign_nbt(pos,label,mode))
    return result
class Region:
    def __init__(self,path):self.path=path;self.chunks={}
    def add(self,cx,cz,raw):self.chunks[(cz%32)*32+cx%32]=zlib.compress(raw,6)
    def save(self):
        self.path.parent.mkdir(parents=True,exist_ok=True);header=bytearray(8192);offset=2
        with self.path.open('wb') as f:
            f.write(header)
            for index,data in sorted(self.chunks.items()):
                record=struct.pack('>I',len(data)+1)+b'\x02'+data;sectors=(len(record)+4095)//4096
                if sectors>=256:raise ValueError('Oversized chunk')
                header[index*4:index*4+4]=((offset<<8)|sectors).to_bytes(4,'big')
                header[4096+index*4:4100+index*4]=struct.pack('>I',int(time.time()))
                f.write(record);f.write(b'\0'*(sectors*4096-len(record)));offset+=sectors
            f.seek(0);f.write(header)
def world(model,path):
    path.mkdir(parents=True,exist_ok=True);regions={}
    pal=[parse_state(s) for s in model.palette];air=0
    for cz in range(-16,16):
        for cx in range(-16,16):
            a=np.asarray(model.a[:,cz*16-MIN:cz*16-MIN+16,cx*16-MIN:cx*16-MIN+16]);sections=[]
            for sy in range(-4,20):
                y=sy*16-BOTTOM
                data=a[y:y+16] if y<HEIGHT else np.zeros((16,16,16),dtype=np.uint16)
                unique,inverse=np.unique(data,return_inverse=True)
                states=n.Compound({'palette':n.List[n.Compound]([pal[int(i)] for i in unique])})
                if len(unique)>1:states['data']=packed(inverse,max(4,math.ceil(math.log2(len(unique)))))
                sections.append(n.Compound({'Y':n.Byte(sy),'block_states':states,'biomes':n.Compound({'palette':n.List[n.String]([n.String('minecraft:deep_ocean')])})}))
            opaque=np.array([not(s.startswith(('minecraft:air','minecraft:water','minecraft:bubble_column'))) for s in model.palette])
            surface=HEIGHT-np.argmax((a!=air)[::-1],axis=0)
            floor=HEIGHT-np.argmax(opaque[a][::-1],axis=0)
            maps={k:packed(floor if k=='OCEAN_FLOOR' else surface,9) for k in ['WORLD_SURFACE','OCEAN_FLOOR','MOTION_BLOCKING','MOTION_BLOCKING_NO_LEAVES']}
            root=n.Compound({'DataVersion':n.Int(DATA_VERSION),'xPos':n.Int(cx),'zPos':n.Int(cz),'yPos':n.Int(-4),'Status':n.String('minecraft:full'),'LastUpdate':n.Long(0),'InhabitedTime':n.Long(0),'isLightOn':n.Byte(0),'sections':n.List[n.Compound](sections),'Heightmaps':n.Compound(maps),'block_entities':n.List[n.Compound](block_entities(model,cx,cz)),'block_ticks':n.List[n.Compound](),'fluid_ticks':n.List[n.Compound](),'PostProcessing':n.List[n.List[n.Short]]([n.List[n.Short]() for _ in range(24)]),'structures':n.Compound({'References':n.Compound(),'starts':n.Compound()})})
            key=(cx//32,cz//32)
            if key not in regions:regions[key]=Region(path/'dimensions/minecraft/overworld/region'/f'r.{key[0]}.{key[1]}.mca')
            regions[key].add(cx,cz,binary(root))
        if cz%4==0:print('World chunks:',(cz+17)*32,flush=True)
    for r in regions.values():r.save()
    dimensions={
        'minecraft:overworld':{'type':'minecraft:overworld','generator':{'type':'minecraft:flat','settings':{'biome':'minecraft:deep_ocean','features':False,'lakes':False,'structure_overrides':[],'layers':[{'block':'minecraft:bedrock','height':1},{'block':'minecraft:stone','height':96},{'block':'minecraft:gravel','height':3},{'block':'minecraft:water','height':27}]}}},
        'minecraft:the_nether':{'type':'minecraft:the_nether','generator':{'type':'minecraft:noise','settings':'minecraft:nether','biome_source':{'type':'minecraft:multi_noise','preset':'minecraft:nether'}}},
        'minecraft:the_end':{'type':'minecraft:the_end','generator':{'type':'minecraft:noise','settings':'minecraft:end','biome_source':{'type':'minecraft:the_end'}}}}
    # 26.1+ split metadata and dimension storage. Legacy WorldGenSettings in level.dat
    # is NOT read by 26.2 and causes "Overworld settings missing" at startup.
    data=tag({'DataVersion':DATA_VERSION,'version':19133,'Version':{'Id':DATA_VERSION,'Name':'26.2','Series':'main','Snapshot':False},'LevelName':'Unstable SMP Simulator','GameType':1,'allowCommands':True,'difficulty_settings':{'difficulty':'normal','hardcore':False,'locked':False},'initialized':True,'Time':0,'LastPlayed':int(time.time()*1000),'DataPacks':{'Enabled':['vanilla','file/unstable_sim_26_2'],'Disabled':[]},'WasModded':True})
    data['Time']=n.Long(0)
    data['spawn']=n.Compound({'pos':n.IntArray([0,176,0]),'pitch':n.Float(0),'yaw':n.Float(180),'dimension':n.String('minecraft:overworld')})
    n.File({'Data':data},gzipped=True).save(path/'level.dat')
    saved=path/'data/minecraft';saved.mkdir(parents=True,exist_ok=True)
    generation=tag({'bonus_chest':False,'seed':2622026,'generate_structures':False,'dimensions':dimensions});generation['seed']=n.Long(2622026)
    n.File({'data':generation,'DataVersion':n.Int(DATA_VERSION)},gzipped=True).save(saved/'world_gen_settings.dat')
    entities(model,path)
def entities(model,path):
    regions={}
    for x,y,z,kind in model.previews:
        u=uuid.uuid5(uuid.NAMESPACE_DNS,'unstable-preview-'+kind);ints=np.frombuffer(u.bytes,dtype='>i4').astype(np.int32)
        item=stack('netherite_chestplate' if kind!='law' else 'iron_chestplate',ench={'protection':4})
        e=tag({'id':'minecraft:armor_stand','Pos':[x+.5,y+.1,z+.5],'Motion':[0.0,0.0,0.0],'Rotation':[180.0,0.0],'NoGravity':True,'Invulnerable':True,'ShowArms':True,'Tags':['unstable_sim_preview'],'CustomName':{'text':kind.upper(),'color':'aqua'},'CustomNameVisible':True,'equipment':{'chest':item,'mainhand':kit_items(kind)[0]}})
        e['UUID']=n.IntArray(ints);cx,cz=x//16,z//16;key=(cx,cz)
        regions.setdefault(key,[]).append(e)
    files={}
    for(cx,cz),es in regions.items():
        key=(cx//32,cz//32)
        if key not in files:files[key]=Region(path/'dimensions/minecraft/overworld/entities'/f'r.{key[0]}.{key[1]}.mca')
        files[key].add(cx,cz,binary(n.Compound({'DataVersion':n.Int(DATA_VERSION),'Position':n.IntArray([cx,cz]),'Entities':n.List[n.Compound](es)})))
    for r in files.values():r.save()
def schematic(model,path):
    """Sponge v3, streaming the large varint byte array instead of copying it into Python lists."""
    path.parent.mkdir(parents=True,exist_ok=True);raw=path.with_suffix('.varints.tmp');length=0
    with raw.open('wb') as f:
        for y in range(HEIGHT):
            a=np.asarray(model.a[y]).ravel();out=np.zeros(len(a)+np.count_nonzero(a>=128),dtype=np.uint8)
            ix=np.arange(len(a))+np.cumsum(a>=128)-(a>=128)
            out[ix]=(a&127)|np.where(a>=128,128,0)
            high=a>=128;out[ix[high]+1]=a[high]>>7;f.write(out.tobytes());length+=len(out)
    def head(f,t,name):
        b=name.encode();f.write(bytes([t])+struct.pack('>H',len(b))+b)
    with gzip.open(path,'wb',compresslevel=6) as f:
        head(f,10,'');head(f,10,'Schematic')
        values={'Version':n.Int(3),'DataVersion':n.Int(DATA_VERSION),'Width':n.Short(SIZE),'Height':n.Short(HEIGHT),'Length':n.Short(SIZE),'Offset':n.IntArray([MIN,BOTTOM,MIN]),'Metadata':tag({'Name':'Unstable SMP Simulator — original six-zone recreation','Author':'Arena user specifications'})}
        for k,v in values.items():head(f,v.tag_id,k);v.write(f)
        head(f,10,'Blocks');palette=n.Compound({s:n.Int(i) for i,s in enumerate(model.palette)});head(f,10,'Palette');palette.write(f)
        head(f,7,'Data');f.write(struct.pack('>i',length))
        with raw.open('rb') as source:
            while chunk:=source.read(1048576):f.write(chunk)
        bes=[]
        for pos,kind in model.chests.items():
            data=chest_nbt(pos,kind);[data.pop(k) for k in ('id','x','y','z')]
            bes.append(n.Compound({'Id':n.String('minecraft:chest'),'Pos':n.IntArray([pos[0]-MIN,pos[1]-BOTTOM,pos[2]-MIN]),'Data':data}))
        for pos,(label,mode) in model.signs.items():
            data=sign_nbt(pos,label,mode);[data.pop(k) for k in ('id','x','y','z')]
            bes.append(n.Compound({'Id':n.String('minecraft:sign'),'Pos':n.IntArray([pos[0]-MIN,pos[1]-BOTTOM,pos[2]-MIN]),'Data':data}))
        value=n.List[n.Compound](bes);head(f,9,'BlockEntities');value.write(f)
        f.write(b'\0\0\0') # Blocks, Schematic, unnamed root compounds.
    raw.unlink()
