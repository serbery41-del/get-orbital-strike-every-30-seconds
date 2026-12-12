"""Deterministic original battle-map design from the user's six-zone specification."""
from pathlib import Path
import math
import numpy as np

MIN=-256
SIZE=512
BOTTOM=-64
TOP=207
HEIGHT=TOP-BOTTOM+1

class Map:
    def __init__(self, scratch):
        self.palette=['minecraft:air'];self.codes={self.palette[0]:0}
        self.a=np.memmap(Path(scratch)/'blocks.raw',dtype=np.uint16,mode='w+',shape=(HEIGHT,SIZE,SIZE))
        self.a[:]=0;self.chests={};self.signs={};self.previews=[]
    def code(self,s):
        if ':' not in s:s='minecraft:'+s
        if s not in self.codes:self.codes[s]=len(self.palette);self.palette.append(s)
        return self.codes[s]
    def box(self,x1,y1,z1,x2,y2,z2,s):
        x1,x2=sorted((x1,x2));y1,y2=sorted((y1,y2));z1,z2=sorted((z1,z2))
        if x2<MIN or x1>=MIN+SIZE or z2<MIN or z1>=MIN+SIZE or y2<BOTTOM or y1>TOP:return
        self.a[max(y1,BOTTOM)-BOTTOM:min(y2,TOP)-BOTTOM+1,max(z1,MIN)-MIN:min(z2,MIN+SIZE-1)-MIN+1,max(x1,MIN)-MIN:min(x2,MIN+SIZE-1)-MIN+1]=self.code(s)
    def put(self,x,y,z,s):self.box(x,y,z,x,y,z,s)
    def disk(self,cx,y,cz,r,s):
        for z in range(cz-r,cz+r+1):
            width=int(math.sqrt(max(0,r*r-(z-cz)**2)));self.box(cx-width,y,z,cx+width,y,z,s)
    def hollow(self,x1,y1,z1,x2,y2,z2,s):
        self.box(x1,y1,z1,x2,y2,z2,s);self.box(x1+1,y1+1,z1+1,x2-1,y2-1,z2-1,'air')
    def chest(self,x,y,z,kit):
        self.put(x,y,z,'chest[facing=south,type=single,waterlogged=false]');self.chests[(x,y,z)]=kit
    def arch(self,x,y,z,axis='x',s='polished_blackstone_bricks'):
        for d in (-3,3):
            self.box(x+d if axis=='x' else x,y,z+d if axis=='z' else z,x+d if axis=='x' else x,y+5,z+d if axis=='z' else z,s)
        self.box(x-2 if axis=='x' else x,y+6,z-2 if axis=='z' else z,x+2 if axis=='x' else x,y+6,z+2 if axis=='z' else z,s)
    def tower(self,x,z,base=72,height=25,r=6,stone='deepslate_bricks'):
        for y in range(base,base+height):
            rr=r if y<base+height-3 else r+1
            for dz in range(-rr,rr+1):
                for dx in range(-rr,rr+1):
                    dist=dx*dx+dz*dz
                    if dist<=rr*rr and (dist>=(rr-2)**2 or (y-base)%6==0):self.put(x+dx,y,z+dz,stone)
            if (y-base)%6==2:
                self.put(x,y,z-r,'purple_stained_glass_pane[north=false,south=false,east=true,west=true,waterlogged=false]')
        for dx,dz in [(r,0),(-r,0),(0,r),(0,-r)]:self.box(x+dx,base+height,z+dz,x+dx,base+height+2,z+dz,stone)
    def ship(self,x,z,heading=0,law=False,sunken=False):
        # 43-block keel, tapered double hull, decks, cabins, two masts, rigging and sails.
        base=58 if sunken else 61
        def b(dx,y,dz,block):
            xx,zz=(dx,dz) if heading==0 else (dz,-dx)
            self.put(x+xx,y,z+zz,block)
        for dz in range(-21,22):
            width=max(1,min(7,int((22-abs(dz))*.7)))
            for dx in range(-width,width+1):
                b(dx,base-3+int(abs(dx)*.35),dz,'dark_oak_planks')
                if abs(dx)==width:
                    for y in range(base-2,base+4):b(dx,y,dz,'spruce_planks' if not law else 'quartz_bricks')
                elif not(sunken and dz>8 and dx>0):b(dx,base+1,dz,'oak_planks')
            if dz%6==0:
                for dx in (-width,width):b(dx,base+4,dz,'oak_fence')
        for dz in (-10,9):
            for y in range(base+2,base+25):b(0,y,dz,'spruce_log[axis=y]')
            for dx in range(-8,9):b(dx,base+22,dz,'spruce_fence')
            for yy in range(9,22):
                width=7 if yy<19 else 6
                for dx in range(-width,width+1):
                    if sunken and (dx+yy)%13==0:continue
                    b(dx,base+yy,dz+1,'white_wool' if law else 'gray_wool')
            for dx in (-6,6):
                for y in range(base+5,base+22):b(dx,y,dz,'iron_chain[axis=y,waterlogged=false]')
        for dx in range(-4,5):
            for dz in range(12,19):
                for y in range(base+2,base+6):
                    if dx in (-4,4) or dz in (12,18) or y==base+5:b(dx,y,dz,'spruce_planks')
        self.chest(x+2,base+2,z+3,'law' if law else 'sea')
        # Anchor with actual chains into the water.
        self.box(x+9,49,z,x+9,base+4,z,'iron_chain[axis=y,waterlogged=false]');self.box(x+7,48,z,x+11,48,z,'blackstone')
    def build(self):
        # Continuous seabed, not disconnected islands on a void floor.
        self.box(-256,-64,-256,255,-64,255,'bedrock')
        self.box(-256,-63,-256,255,32,255,'stone')
        self.box(-256,33,-256,255,35,255,'gravel')
        self.box(-256,36,-256,255,62,255,'water[level=0]')
        # Natural seabed ridges and sand bars, deterministic per column.
        for z in range(-250,251):
            for x in range(-250,251):
                h=35+int(2*math.sin(x*.047)+2*math.cos(z*.063)+math.sin((x+z)*.1))
                self.box(x,34,z,x,h,z,'sand' if (x+z)%17<5 else 'gravel')
        self.island();self.sea();self.outpost();self.bridge();self.crater();self.lobby()
        self.a.flush()
        return self
    def island(self):
        for z in range(-79,80):
            for x in range(-79,80):
                angle=math.atan2(z,x);r=math.hypot(x,z)
                edge=74+4*math.sin(angle*11)+2*math.cos(angle*19)
                if r>edge:continue
                h=64+int(10*(1-r/edge))+int(2*math.sin(x*.4)*math.cos(z*.3))
                self.box(x,36,z,x,h,z,'basalt[axis=y]' if (x*7+z)%13<3 else 'blackstone')
        self.disk(0,73,0,47,'deepslate_tiles');self.disk(0,74,0,35,'polished_blackstone')
        # Circular ruined ramparts with gothic openings and battlement gaps.
        for deg in range(360):
            a=math.radians(deg);x=round(53*math.cos(a));z=round(53*math.sin(a));h=12+(deg//17)%4
            if abs(z)<5 and abs(x)>45:continue
            if deg%47<5:h=5
            self.box(x-1,69,z-1,x+1,74+h,z+1,'deepslate_bricks')
            if deg%14<3:self.box(x-1,75+h,z-1,x+1,76+h,z+1,'cracked_deepslate_bricks')
            if deg%30==0:self.box(x,76,z,x,80,z,'purple_stained_glass')
        for x,z in [(-39,-39),(39,-39),(-39,39),(39,39)]:self.tower(x,z)
        # Tower/sanctum: accessible stories, ruined pointed roof ending at Y=112.
        self.hollow(-14,74,-25,14,99,-5,'polished_blackstone_bricks')
        self.box(-4,75,-25,4,80,-24,'air');self.box(-4,75,-6,4,80,-5,'air')
        for y in (82,90):
            self.box(-13,y,-24,13,y,-6,'deepslate_tiles');self.box(-2,y,-24,2,y,-21,'air')
        self.box(-3,75,-23,-3,98,-23,'ladder[facing=east,waterlogged=false]')
        for y in range(100,113):
            r=max(0,13-(y-100));self.box(-r,y,-15-r,r,y,-15+r,'blackstone');self.box(-max(r-1,0),y,-15-max(r-1,0),max(r-1,0),y,-15+max(r-1,0),'air' if r>1 else 'basalt[axis=y]')
        self.put(0,112,-15,'soul_lantern[hanging=false,waterlogged=false]')
        for x in (-14,14):
            for z in range(-22,-6,4):
                self.box(x,85,z,x,88,z,'purple_stained_glass');self.put(x,87,z,'air')
        for x,z in [(-20,10),(20,10),(-20,30),(20,30)]:
            self.box(x,75,z,x+5,78,z,'obsidian');self.put(x+2,79,z,'crying_obsidian')
        for x,z in [(-10,20),(10,25),(25,-5),(-25,-5)]:self.box(x,75,z,x+1,76,z+1,'cobweb')
        for x,z in [(-16,0),(16,0),(0,32)]:
            self.box(x-1,74,z-1,x+1,76,z+1,'obsidian');self.put(x,77,z,'bedrock')
        for x,z in [(-30,-10),(30,-10),(-30,25),(30,25)]:
            self.box(x,75,z,x,88,z,'iron_chain[axis=y,waterlogged=false]');self.put(x,74,z,'soul_lantern[hanging=true,waterlogged=false]')
        # Crypt, reachable ladder shaft and working sticky-piston cap with a lever.
        self.hollow(-19,42,0,19,60,32,'deepslate_bricks');self.box(-17,43,2,17,44,30,'soul_sand')
        self.box(-4,44,12,4,45,20,'polished_blackstone');self.put(0,46,16,'soul_campfire[lit=true,signal_fire=false,waterlogged=false,facing=north]')
        for x in (-14,14):
            for z in (6,26):self.box(x,45,z,x,57,z,'chiseled_deepslate');self.put(x,58,z,'soul_lantern[hanging=false,waterlogged=false]')
        self.box(23,45,8,27,75,12,'deepslate_bricks');self.box(24,45,9,26,75,11,'air')
        self.box(24,45,10,24,74,10,'ladder[facing=east,waterlogged=false]');self.box(18,45,9,25,48,11,'air')
        self.put(25,75,10,'dark_oak_trapdoor[facing=north,half=bottom,open=false,powered=false,waterlogged=false]')
        self.put(28,74,10,'sticky_piston[facing=west,extended=false]');self.put(28,75,10,'lever[face=floor,facing=north,powered=false]')
        for x in (-12,12):self.chest(x,45,16,'crypt')
        self.chest(8,75,-10,'wemmbu');self.chest(-8,75,-10,'flame')
    def sea(self):
        for i,(cx,cz,r,h) in enumerate([(-195,-110,18,34),(-155,-35,13,23),(-208,50,20,31),(-112,104,15,22),(-100,-112,10,17),(-175,125,12,19)]):
            for y in range(42,63+h):
                radius=max(1,int(r*(1-(max(y-59,0)/(h+5)))+2*math.sin(y*.8+i)))
                self.disk(cx+(y//9)%3,y,cz,radius,'blue_ice' if y%6<2 else 'packed_ice')
        self.ship(-145,-105,sunken=True);self.ship(-160,65,heading=1,sunken=True)
        for x,z,down in [(-108,25,False),(-185,0,False),(-135,120,True),(-210,-65,True)]:
            self.box(x-1,35,z-1,x+1,35,z+1,'magma_block' if down else 'soul_sand')
            self.box(x-1,36,z-1,x+1,62,z+1,'bubble_column[drag='+str(down).lower()+']')
    def bridge(self):
        for x in range(10,146):
            # Small traversable blast gaps plus a larger pearl clutch gap.
            if 75<=x<=78 or 111<=x<=115:continue
            for z in range(-6,7):
                if (x*7+z*3)%43==0 and abs(z)>2:continue
                self.put(x,86,z,'crying_obsidian' if (x+z)%11==0 else 'obsidian')
            if x%9==0:
                for z in (-7,7):self.box(x,87,z,x,91,z,'obsidian')
            if x%25==0:
                for z in (-5,5):self.box(x,63,z,x,85,z,'polished_basalt[axis=y]')
        # Ascents link courtyard to sky bridge, and bridge to Law base.
        for i in range(13):self.box(4+i,74+i,-3,4+i,74+i,3,'polished_blackstone_bricks')
        for i in range(19):self.box(144+i,86-i,-3,144+i,86-i,3,'quartz_block')
        for x in (64,104):
            self.box(x,87,9,x+3,112,12,'obsidian');self.box(x-3,113,5,x+7,113,15,'crying_obsidian')
            self.box(x+1,87,8,x+1,112,8,'ladder[facing=north,waterlogged=false]')
    def outpost(self):
        for z in range(-88,89):
            for x in range(148,239):
                if ((x-193)/45)**2+(z/90)**2>1+.045*math.sin(z*.29):continue
                self.box(x,36,z,x,65,z,'stone_bricks');self.box(x,66,z,x,67,z,'quartz_bricks')
        for x in (159,226):
            for z in (-72,72):
                for y in range(36,68):self.disk(x,y,z,8,'stone_bricks' if y<66 else 'quartz_bricks')
        self.hollow(164,68,-38,218,81,38,'quartz_bricks');self.box(182,68,-39,198,75,-37,'air');self.box(164,68,-6,165,74,6,'air')
        self.box(173,81,-25,209,81,25,'air')
        for x in (174,208):
            for z in (-25,25):self.box(x,68,z,x,80,z,'quartz_pillar[axis=y]')
        self.box(165,73,-37,217,73,-37,'gold_block');self.box(165,73,37,217,73,37,'gold_block')
        for x in (159,226):
            for z in (-72,72):self.tower(x,z,68,23,5,'quartz_bricks')
        for x in (176,202):
            for z in (-58,53):
                self.box(x-6,68,z-5,x+6,68,z+5,'oak_planks')
                for h in range(7):self.box(x-6+h,69+h,z-5,x+6-h,69+h,z+5,'white_wool' if h%2 else 'yellow_wool')
                self.box(x-3,69,z-5,x+3,72,z-5,'air');self.chest(x,69,z,'law')
        for x,z in [(176,-15),(208,15)]:
            self.box(x-1,64,z-1,x+1,66,z+1,'iron_block');self.put(x,67,z,'beacon');self.put(x,82,z,'air')
            # Clear a sky shaft so the beacon can actually activate.
            self.box(x,68,z,x,100,z,'air')
        for x,z in [(124,-60),(124,55),(202,119)]:self.ship(x,z,law=True)
        # Piers connect anchored galleons to the base.
        self.box(122,64,-62,154,65,-58,'spruce_planks');self.box(122,64,53,154,65,57,'spruce_planks');self.box(200,64,80,204,65,116,'spruce_planks')
    def crater(self):
        for z in range(109,236):
            for x in range(-124,125):
                r=math.hypot(x,z-173)
                if (x/124)**2+((z-173)/64)**2>1+.04*math.sin(x*.27):continue
                h=68+int(2*math.sin(x*.19)*math.cos(z*.11))
                self.box(x,36,z,x,h,z,'netherrack' if ((x*73428767)^(z*912931))%11<6 else 'blackstone')
                if r<35:
                    floor=44+int(25*(r/35)**1.7)
                    self.box(x,floor,z,x,95,z,'air')
                    self.put(x,floor,z,['black_concrete','magma_block','black_stained_glass','netherrack'][((x*73856093)^(z*19349663))%4])
                elif r<42:self.box(x,h+1,z,x,h+1+(int(r)%3),z,'basalt[axis=y]')
        for x,z in [(-65,140),(65,180),(-50,210)]:
            self.box(x,69,z,x+3,96,z+3,'blackstone');self.box(x-2,97,z-2,x+5,97,z+5,'obsidian')
            self.chest(x+1,98,z+1,'wemmbu')
        # Combat route from fortress to crater's rim, stepping from Y=74 to 69.
        for z in range(48,132):self.box(-3,69+(131-z)//20,z,3,69+(131-z)//20,z,'polished_blackstone_bricks')
    def lobby(self):
        self.box(-27,174,-23,27,174,23,'tinted_glass');self.box(-23,174,-19,23,174,19,'glass')
        for x in (-27,27):self.box(x,175,-23,x,179,23,'quartz_pillar[axis=y]')
        for z in (-23,23):self.box(-27,175,z,27,179,z,'quartz_pillar[axis=y]')
        for x,z in [(-27,-23),(27,-23),(-27,23),(27,23)]:self.tower(x,z,174,17,3,'quartz_bricks')
        self.box(-25,188,-21,25,189,-17,'quartz_bricks');self.box(-25,188,17,25,189,21,'quartz_bricks')
        for x,mode,label in [(-18,1,'1v1 DUEL'),(-6,2,'2 v 40 LAW'),(6,3,'4-WAY CHAOS'),(18,4,'RESET MAP')]:
            self.put(x,175,10,'polished_blackstone');self.put(x,176,10,'stone_button[face=floor,facing=north,powered=false]')
            self.put(x,176,12,'oak_sign[rotation=8,waterlogged=false]');self.signs[(x,176,12)]=(label,mode)
        for x,kit in [(-18,'wemmbu'),(-6,'flame'),(6,'wraith'),(18,'law')]:
            self.chest(x,175,-12,kit);self.previews.append((x,175,-15,kit))
        self.put(0,175,18,'ender_chest[facing=north,waterlogged=false]')

# Component-format item data are shared by world chests, reset commands and bot kits.
def stack(name,count=1,ench=None,**components):
    if ench:components['minecraft:enchantments']={'minecraft:'+k:v for k,v in ench.items()}
    return {'id':'minecraft:'+name,'count':count,**({'components':components} if components else {})}

def kit_items(name):
    common=[stack('totem_of_undying'),stack('ender_pearl',16),stack('golden_apple',32),stack('cooked_beef',32)]
    kits={
        'wemmbu':[stack('mace',ench={'density':5,'wind_burst':3,'unbreaking':3}),stack('wind_charge',64),stack('elytra',ench={'unbreaking':3}),stack('firework_rocket',64),stack('cobweb',32),stack('diamond_sword',ench={'sharpness':5})],
        'flame':[stack('netherite_sword',ench={'sharpness':5,'unbreaking':3}),stack('obsidian',64),stack('end_crystal',64),stack('respawn_anchor',32),stack('glowstone',64),stack('crossbow',ench={'multishot':1,'quick_charge':3}),stack('firework_rocket',64,**{'minecraft:fireworks':{'flight_duration':1,'explosions':[{'shape':'large_ball','colors':[16711680],'has_trail':True,'has_twinkle':False}]}})],
        'wraith':[stack('trident',ench={'riptide':3,'unbreaking':3}),stack('diamond_sword',ench={'sharpness':5}),stack('splash_potion',**{'minecraft:potion_contents':{'potion':'minecraft:strong_swiftness'}}),stack('wind_charge',64)],
        'law':[stack('iron_sword',ench={'sharpness':2}),stack('crossbow',ench={'quick_charge':2}),stack('arrow',64),stack('shield'),stack('cobblestone',64),stack('iron_pickaxe'),stack('oak_boat')],
        'crypt':[stack('totem_of_undying') for _ in range(5)]+[stack('wind_charge',64),stack('ender_pearl',16)],
        'sea':[stack('trident',ench={'riptide':3}),stack('potion',**{'minecraft:potion_contents':{'potion':'minecraft:long_water_breathing'}}),stack('cooked_cod',24),stack('ender_pearl',8)]
    }
    return kits[name]+common
