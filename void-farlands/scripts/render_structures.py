#!/usr/bin/env python3
"""Optional actual-template isometric previews (pip install Pillow). Not AI concept art.
Palette/positions come from final NBTs; block models are simplified cuboids.
"""
from PIL import Image, ImageDraw, ImageFont
from pathlib import Path
from nbt_templates import load
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'previews'
COLORS={'air':None,'obsidian':(33,25,48),'crying_obsidian':(100,55,164),'polished_blackstone_bricks':(63,57,75),
'blackstone':(49,45,59),'polished_basalt':(80,76,89),'basalt':(76,73,84),'end_stone':(163,168,123),
'end_stone_bricks':(189,187,144),'purpur_block':(150,105,161),'purpur_pillar':(178,131,184),
'sea_lantern':(182,245,238),'end_rod':(221,237,224),'amethyst_block':(139,88,186),'bookshelf':(100,76,55),
'chest':(178,122,50),'purple_stained_glass_pane':(135,69,158),'purple_concrete':(92,45,125),
'magenta_concrete':(168,57,145),'pink_concrete':(192,104,143),'blue_terracotta':(75,66,109),'gray_concrete':(57,59,63)}

def render(name):
    doc=load(ROOT/'src/main/resources/data/voidfarlands/structure'/f'{name}.nbt')
    palettes=doc['palette']; blocks={tuple(b['pos']):palettes[b['state']] for b in doc['blocks'] if palettes[b['state']]['Name']!='minecraft:air'}
    sx,sy,sz=8,4,8
    def project(x,y,z): return ((x-z)*sx,(x+z)*sy-y*sz)
    points=[project(x,y,z) for x,y,z in blocks]
    minx=min(x for x,y in points)-30; maxx=max(x for x,y in points)+30
    miny=min(y for x,y in points)-40; maxy=max(y for x,y in points)+50
    im=Image.new('RGB',(int(maxx-minx),int(maxy-miny)),(12,10,23));draw=ImageDraw.Draw(im)
    def box(x,y,z,a,b,c,color):
        def p(xx,yy,zz):
            px,py=project(xx,yy,zz);return (px-minx,py-miny)
        def face(vertices,factor):
            col=tuple(min(255,int(v*factor)) for v in color)
            draw.polygon([p(*v) for v in vertices],fill=col)
        face([(x,y,z+c),(x+a,y,z+c),(x+a,y+b,z+c),(x,y+b,z+c)],0.65)
        face([(x+a,y,z),(x+a,y,z+c),(x+a,y+b,z+c),(x+a,y+b,z)],0.84)
        face([(x,y+b,z),(x+a,y+b,z),(x+a,y+b,z+c),(x,y+b,z+c)],1.13)
    for (x,y,z),s in sorted(blocks.items(),key=lambda item:sum(item[0])):
        n=s['Name'].removeprefix('minecraft:'); props=s.get('Properties',{})
        color=COLORS.get(n)
        if color is None:
            if n=='air':continue
            color=COLORS.get(n.replace('_stairs','').replace('_slab','').replace('_wall',''),(93,83,104))
            if 'blackstone' in n:color=(64,57,75)
            elif 'purpur' in n:color=(152,110,166)
            elif 'end_stone' in n:color=(189,187,144)
        if n.endswith('_slab'):
            box(x,y+(0.5 if props.get('type')=='top' else 0),z,1,0.5,1,color)
        elif n.endswith('_stairs'):
            top=props.get('half')=='top';box(x,y+(0.5 if top else 0),z,1,0.5,1,color)
            xx,zz,w,d=x,z,1,1
            f=props.get('facing','north')
            if f=='north':d=0.5
            elif f=='south':zz+=0.5;d=0.5
            elif f=='west':w=0.5
            else:xx+=0.5;w=0.5
            box(xx,y+(0 if top else 0.5),zz,w,0.5,d,color)
        elif n.endswith('_pane'):box(x+0.42,y,z,0.16,1,1,color)
        elif n.endswith('_wall'):box(x+0.2,y,z+0.2,0.6,1,0.6,color)
        elif n=='end_rod':box(x+0.4,y,z+0.4,0.2,1,0.2,color)
        else:box(x,y,z,1,1,1,color)
    OUT.mkdir(exist_ok=True); im.save(OUT/(name+'.png'));return im

def main():
    names=['void_sanctum','loot_vault','ruined_bridge','farlands_monolith','farlands_spire','suspended_monolith']
    sheet=Image.new('RGB',(1500,1200),(12,10,23));d=ImageDraw.Draw(sheet)
    font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',22)
    title=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',32)
    d.text((40,20),'VOID FARLANDS / ARCHITECTURE UPDATE',font=title,fill=(225,215,244))
    d.text((40,65),'Actual NBT geometry • adapted from Repurposed Structures • simplified block models',font=font,fill=(153,145,176))
    for i,name in enumerate(names):
        im=render(name);im.thumbnail((470,465),Image.Resampling.LANCZOS)
        x=(i%3)*500+(500-im.width)//2;y=125+(i//3)*530
        sheet.paste(im,(x,y));d.text(((i%3)*500+28,y+467),name.replace('_',' ').upper(),font=font,fill=(208,196,228))
    sheet.save(OUT/'architecture-overview.png')
if __name__=='__main__':main()
