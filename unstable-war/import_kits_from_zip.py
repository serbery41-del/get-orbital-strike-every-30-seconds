#!/usr/bin/env python3
"""Inspect a real VexBot kit ZIP, preserve typed NBT and generate exact slot functions.
Never extracts archive paths, never executes commands stored inside item data.
"""
import argparse,base64,copy,hashlib,io,json,re,sys,zipfile
from pathlib import Path
import nbtlib as n
PRIORITY=['Spoke','SpokeIsHeret','SpokeNewVIdeo','SpokeAfterPurgatoryV4','Spoke99Accuracy','SpokeIsHereNull','SpokeNull_2','spokestrong','spokepurgatory','spokefarlands','spokezam','NullSpokeArmy','clownpeirce','ClownPierce','ClownPiercet','LawCommander','lawsoliderHQ_2','lawsoliderHQ_3','lawsoliderHQ_4','lawsoliderHQ_5','lawsoliderHQ_6','mafia','mafia_kit_upgraded','NullSolider','NullArmy','enderchest','Pvp-Mace','Pvp-Spearmace','Pvp-Smp','Pvp-Nethop','carts','insta_cart_kit']
MATCH=re.compile(r'spoke|clown|law|bandit|mafia|null|army|^enderchest$|^pvp-|^carts$|^insta_cart',re.I)
def tag(v):
    if isinstance(v,n.Base):return v
    if isinstance(v,bool):return n.Byte(v)
    if isinstance(v,int):return n.Int(v) if -(2**31)<=v<2**31 else n.Long(v)
    if isinstance(v,float):return n.Double(v)
    if isinstance(v,str):return n.String(v)
    if isinstance(v,dict):return n.Compound({k:tag(x) for k,x in v.items()})
    if isinstance(v,list):
        if not v:return n.List[n.Compound]()
        values=[tag(x) for x in v];return n.List[type(values[0])](values)
    raise ValueError('Unsupported JSON value '+repr(v))
def plain(v):
    if isinstance(v,dict):return {k:plain(x) for k,x in v.items()}
    if isinstance(v,(list,n.List,n.Array)):return [plain(x) for x in v]
    if isinstance(v,n.String):return str(v)
    if isinstance(v,n.Float) or isinstance(v,n.Double):return float(v)
    if isinstance(v,n.Numeric):return int(v)
    return v

def slot_name(i,ender=False):
    i=int(i)
    if ender:
        if not 0<=i<=26:raise ValueError('Bad ender slot '+str(i))
        return 'enderchest.'+str(i)
    if 0<=i<=8:return 'hotbar.'+str(i)
    if 9<=i<=35:return 'inventory.'+str(i-9)
    if 36<=i<=40:return {36:'armor.feet',37:'armor.legs',38:'armor.chest',39:'armor.head',40:'weapon.offhand'}[i]
    raise ValueError('Unknown inventory slot '+str(i))

def item(raw,path,notes):
    if not isinstance(raw,dict):raise ValueError(path+': item must be object')
    extra=set(raw)-{'id','count','components','vexbot:nbt'}
    if extra:raise ValueError(path+': unmapped item fields '+repr(sorted(extra)))
    # VexBot's exact serialized NBT retains byte/int arrays, custom-data booleans, etc.
    if 'vexbot:nbt' in raw:
        encoded=base64.b64decode(raw['vexbot:nbt'],validate=True)
        result=n.Compound(n.File.parse(io.BytesIO(encoded)))
        structured={k:v for k,v in raw.items() if k!='vexbot:nbt'}
        if plain(result)!=structured:notes.append({'path':path,'kind':'typed_nbt_preferred','detail':'Serialized VexBot NBT differs from lossy JSON view; typed item retained verbatim.'})
    else:result=tag({k:v for k,v in raw.items() if k!='vexbot:nbt'})
    if not isinstance(result.get('id'),n.String):raise ValueError(path+': missing item id')
    if not 1<=int(result.get('count',1))<=99:raise ValueError(path+': count outside 26.2 codec range')
    result.setdefault('count',n.Int(1))
    # Recursively normalize nested items and preserve their native NBT types.
    comp=result.get('components',{})
    for key,value in list(comp.items()):
        if not re.fullmatch(r'!?[a-z0-9_.-]+:[a-z0-9_./-]+',key):raise ValueError(path+': invalid component key '+key)
        if key in ('minecraft:custom_name','minecraft:item_name'):
            # 26.2 text components accept native strings or compounds. Do not stringify JSON.
            if isinstance(value,n.String) and str(value).startswith('{'):
                try:comp[key]=tag(json.loads(str(value)));notes.append({'path':path,'kind':'text_json_decoded','component':key})
                except json.JSONDecodeError:pass
        if key=='minecraft:container':
            for entry in value:
                if set(entry)-{'slot','item'}:raise ValueError(path+': unknown container entry fields')
                entry['item']=item(plain(entry['item']),path+'/container/'+str(entry['slot']),notes) if 'vexbot:nbt' in entry['item'] else normalize_nested(entry['item'],path,notes)
        if key in ('minecraft:charged_projectiles','minecraft:bundle_contents'):
            for i,x in enumerate(value):value[i]=normalize_nested(x,path+'/'+key,notes)
        if key=='minecraft:block_entity_data' and any(x in value for x in ('Command','command')):
            notes.append({'path':path,'kind':'embedded_command_block','detail':'Command-bearing item preserved as data; never executed by importer or tests. Only place it if you trust its source.'})
        if key=='minecraft:custom_data':notes.append({'path':path,'kind':'custom_mod_data','detail':'Preserved. Special powers require the original external mod; no behavior invented.'})
    return result

def normalize_nested(value,path,notes):
    # Already typed NBT must not be flattened (would turn booleans/arrays into ints/lists).
    if not isinstance(value,n.Compound):raise ValueError(path+': nested item not compound')
    if 'id' not in value:raise ValueError(path+': nested item missing id')
    for key,v in value.get('components',{}).items():
        if key=='minecraft:container':
            for e in v:normalize_nested(e['item'],path+'/container',notes)
        if key in ('minecraft:bundle_contents','minecraft:charged_projectiles'):
            for e in v:normalize_nested(e,path+'/nested',notes)
    return value

def spec(it):
    entries=[]
    for k,v in it.get('components',{}).items():entries.append(k if k.startswith('!') else k+'='+v.snbt().replace('\n','\\n').replace('\r','\\r').replace('\t','\\t'))
    return str(it['id'])+('['+','.join(entries)+']' if entries else '')+' '+str(int(it['count']))
def encode_item(it):
    b=io.BytesIO();n.File(it).write(b)
    # Include the exact native serialization so VexBot need not reconstruct lossy JSON.
    d=plain(it);d['vexbot:nbt']=base64.b64encode(b.getvalue()).decode();return d

def run(archive,out,pack):
    out=Path(out);pack=Path(pack);out.mkdir(parents=True,exist_ok=True)
    kitdir=out/'vexbot_kits';kitdir.mkdir(exist_ok=True)
    functions=pack/'data/unstable_war/function';functions.mkdir(parents=True,exist_ok=True)
    report={'archive_sha256':hashlib.sha256(Path(archive).read_bytes()).hexdigest(),'schema':'VexBot numeric player inventory slots 0..40, optional ender map 0..26; optional per-item base64 vexbot:nbt','slot_map':{str(i):slot_name(i) for i in range(41)},'icons_ignored':[],'inspected':[],'imported':[],'rejected':[],'missing_priority':[]}
    kits={};seen=set()
    with zipfile.ZipFile(archive) as z:
        if sum(i.file_size for i in z.infolist())>150_000_000:raise ValueError('Archive uncompressed size limit exceeded')
        for info in sorted(z.infolist(),key=lambda x:x.filename.casefold()):
            name=Path(info.filename).name
            if not name.lower().endswith('.json'):continue
            if name.lower().endswith('.icon.json'):report['icons_ignored'].append(info.filename);continue
            stem=name[:-5];data=json.loads(z.read(info).decode('utf-8-sig'));seen.add(stem)
            report['inspected'].append({'source':info.filename,'fields':list(data) if isinstance(data,dict) else 'NON_OBJECT','selected':bool(MATCH.search(stem))})
            if not MATCH.search(stem):continue
            slug=re.sub('[^a-z0-9_]','_',stem.lower())
            if slug in kits:slug+='_'+hashlib.sha256(info.filename.encode()).hexdigest()[:8]
            notes=[]
            try:
                if not isinstance(data,dict):raise ValueError('Kit root is not an object')
                unknown=[k for k in data if k!='ender' and not k.isdecimal()]
                if unknown:raise ValueError('Unmapped root fields '+repr(unknown))
                slots={slot_name(k):item(v,info.filename+'/'+k,notes) for k,v in data.items() if k!='ender'}
                ender=data.get('ender',{})
                if not isinstance(ender,dict):raise ValueError('ender must be a numeric-slot object')
                slots.update({slot_name(k,True):item(v,info.filename+'/ender/'+k,notes) for k,v in ender.items()})
                # Exact replacement: empty slots are explicitly cleared, including the echest.
                commands=['execute unless entity @s[type=minecraft:player] run return 0']
                for slot in [slot_name(i) for i in range(41)]+[slot_name(i,True) for i in range(27)]:commands.append('item replace entity @s '+slot+' with '+(spec(slots[slot]) if slot in slots else 'minecraft:air'))
                folder=functions/'kits';folder.mkdir(exist_ok=True);assert all('\n' not in c and '\r' not in c for c in commands), 'Multiline function command'
                (folder/(slug+'.mcfunction')).write_text('\n'.join(commands)+'\n')
                native={}
                for k,v in data.items():
                    if k=='ender':native[k]={s:encode_item(slots[slot_name(s,True)]) for s in v}
                    else:native[k]=encode_item(slots[slot_name(k)])
                (kitdir/('war_'+slug+'.json')).write_text(json.dumps(native,ensure_ascii=False,indent=2)+'\n')
                kits[slug]={'name':stem,'source':info.filename,'slug':slug,'id':len(kits)+1,'side':'spoke' if 'spoke' in stem.lower() else 'clown' if re.search('clown|law|mafia|bandit',stem,re.I) else 'utility','slots':slots}
                report['imported'].append({'name':stem,'slug':slug,'slots':len(slots),'sha256':hashlib.sha256(z.read(info)).hexdigest(),'notes':notes})
                print('IMPORTED',stem,'slots',len(slots),'notes',len(notes),flush=True)
            except (ValueError,TypeError,KeyError,n.CastError) as e:
                report['rejected'].append({'name':stem,'source':info.filename,'error':str(e),'notes':notes});print('REJECTED',stem,str(e),flush=True)
    report['missing_priority']=[k for k in PRIORITY if k not in seen]
    (out/'import-report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n')
    catalogue=[{k:v for k,v in x.items() if k!='slots'} for x in kits.values()]
    (out/'kit-catalogue.json').write_text(json.dumps(catalogue,indent=2)+'\n')
    return kits,report
if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('archive',type=Path);p.add_argument('--output',type=Path,default=Path('imported'));p.add_argument('--datapack',type=Path,default=Path('unstable_war_26_2'));a=p.parse_args();kits,report=run(a.archive,a.output,a.datapack)
    print('Imported',len(kits),'Rejected',len(report['rejected']),'Missing priority',report['missing_priority'])
    if report['rejected']:sys.exit(2)
