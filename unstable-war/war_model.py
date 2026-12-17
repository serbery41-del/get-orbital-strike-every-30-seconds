"""Original land war arena, using the existing project's tested voxel/Anvil primitives."""
import sys,math
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parent.parent/'unstable-smp-simulator'))
from map_model import Map,MIN,BOTTOM
# One source of truth: floor is feet_y-1, two clear air blocks above.
DESTINATIONS={'to_lobby':(0,180,0,180,0),'to_spoke_side':(-152,92,-64,-65,0),'to_clown_side':(152,82,64,115,0),'to_arena_center':(0,70,0,90,0),'spectate_war':(0,151,0,0,25)}
# trigger IDs and physical control locations are shared with the datapack generator.
CONTROLS=[(-15,-11,'SPOKE SIDE',1),(-5,-11,'CLOWN SIDE',2),(5,-11,'KIT CATALOG',3),(15,-11,'WAR MODES',4),(-15,11,'DEPLOY',5),(-5,11,'CENTER',6),(5,11,'SPECTATE',7),(15,11,'RESET MAP',8)]
class WarMap(Map):
    def build(self):
        self.box(-256,-64,-256,255,-64,255,'bedrock');self.box(-256,-63,-256,255,38,255,'stone')
        for z in range(-256,256):
            for x in range(-256,256):
                ridge=22*math.exp(-((x+154)/65)**2-((z+62)/130)**2)
                east=12*math.exp(-((x-154)/70)**2-((z-64)/125)**2)
                h=int(65+ridge+east+2.2*math.sin(x*.037)*math.cos(z*.043)+1.2*math.sin((x+z)*.093))
                self.box(x,39,z,x,h-3,z,'deepslate');self.box(x,h-2,z,x,h,z,'tuff' if (x*1337^z*79)%9<3 else 'cobbled_deepslate')
        # Shared broken causeway with generous headroom and two flanking routes.
        for x in range(-215,216):
            h=69+round(21*max(0,(-x-35)/180)) if x<0 else 69+round(11*max(0,(x-35)/180))
            self.box(x,h-2,-6,x,h,6,'polished_blackstone_bricks');self.box(x,h+1,-6,x,h+9,6,'air')
        for z in (-36,36):
            for x in range(-100,101):
                self.box(x,65,z-3,x,67,z+3,'obsidian');self.box(x,68,z-3,x,76,z+3,'air')
        # Craters avoid the central spawn pad and causeway; hashed irregular rims.
        for cx,cz,r in [(-45,65,19),(45,-65,22),(-12,106,14),(70,85,16),(-86,-81,13)]:
            for z in range(cz-r-3,cz+r+4):
                for x in range(cx-r-3,cx+r+4):
                    d=math.hypot(x-cx,z-cz)
                    if d>r+2:continue
                    floor=54+int(12*min(d/r,1)**2)
                    self.box(x,floor+1,z,x,100,z,'air');self.box(x,floor-2,z,x,floor,z,'blackstone' if (x*7^z*13)%3 else 'crying_obsidian')
        for x,z,height in [(-60,24,9),(-26,-31,13),(28,32,10),(60,-23,15),(-80,55,8),(82,49,12)]:
            self.hollow(x-4,68,z-4,x+4,68+height,z+4,'obsidian');self.box(x-2,69,z-5,x+2,72,z+5,'air')
            self.box(x-4,68+height,z-4,x,68+height+3,z-4,'crying_obsidian')
            self.box(x+5,68,z+3,x+7,69,z+5,'cobweb')
        # Water/trident trenches with walk-out stairs and separate mace/drop lanes.
        for z in (-53,53):
            self.box(-56,64,z-3,56,67,z+3,'obsidian');self.box(-54,65,z-2,54,68,z+2,'water[level=0]')
        for x in (-60,60):
            self.box(x-3,67,-17,x+3,98,-11,'obsidian');self.box(x-4,98,-18,x+4,98,-10,'crying_obsidian')
            self.box(x,68,-10,x,99,-10,'ladder[facing=south,waterlogged=false]')
        self.fortress(-154,-64,91,True);self.fortress(154,64,81,False)
        # Reachable elevated ridge perches; stair ramps every block, not floating platforms.
        for x0,z0 in [(-193,-105),(-115,-103)]:
            for step in range(25):self.box(x0,91+step,z0+step,x0+5,91+step,z0+step+2,'dark_prismarine')
            self.box(x0-2,115,z0+21,x0+7,115,z0+30,'obsidian')
        # Arena staging pads are repaired/air-cleared by every TP and covered by reset.
        for name,(x,y,z,yaw,pitch) in DESTINATIONS.items():
            if name=='to_lobby':continue
            self.box(x-4,y-2,z-4,x+4,y-1,z+4,'reinforced_deepslate');self.box(x-3,y,z-3,x+3,y+4,z+3,'air')
            self.box(x-1,y-1,z-1,x+1,y-1,z+1,'sea_lantern')
        # Protected, enclosed lobby. Reset bounds stop at Y159 and never touch this hub.
        self.box(-24,178,-20,24,179,20,'reinforced_deepslate')
        self.hollow(-24,180,-20,24,187,20,'tinted_glass');self.box(-22,180,-18,22,186,18,'air')
        self.box(-24,188,-20,24,188,20,'dark_prismarine')
        for x in range(-20,21,5):self.box(x,179,-17,x,179,17,'sea_lantern')
        for x,z,label,mode in CONTROLS:
            self.box(x-2,179,z-2,x+2,179,z+2,'cyan_concrete' if mode in [1,3,5] else 'red_concrete')
            self.put(x,180,z,'oak_sign[rotation=0,waterlogged=false]');self.signs[(x,180,z)]=(label,mode)
            self.put(x+2,180,z,'stone_button[face=floor,facing=north,powered=false]')
            # Standing on the pad behind the sign performs the same action.
            self.put(x,179,z+3,'gold_block')
        # Dedicated return pads at both bases and center, with warp signs.
        for x,y,z in [(-144,92,-64),(144,82,64),(0,70,10)]:
            self.box(x-2,y-1,z-2,x+2,y-1,z+2,'reinforced_deepslate');self.box(x-2,y,z-2,x+2,y+3,z+2,'air')
            self.put(x,y-1,z,'gold_block');self.put(x+2,y,z,'oak_sign[rotation=4,waterlogged=false]');self.signs[(x+2,y,z)]=('RETURN LOBBY',9)
        return self
    def fortress(self,x,z,y,spoke):
        wall='deepslate_bricks' if spoke else 'polished_blackstone_bricks';accent='dark_prismarine' if spoke else 'crimson_planks'
        self.box(x-46,60,z-39,x+46,y,z+39,'blackstone');self.box(x-45,y,z-38,x+45,y,z+38,'obsidian')
        self.hollow(x-46,y+1,z-39,x+46,y+13,z+39,wall);self.box(x-44,y+1,z-37,x+44,y+13,z+37,'air')
        for sx in (-1,1):
            for sz in (-1,1):self.tower(x+sx*40,z+sz*33,y,27 if spoke else 22,7,wall)
        for xx in range(x-44,x+45,4):
            self.box(xx,y+14,z-39,xx+1,y+16,z-38,accent);self.box(xx,y+14,z+38,xx+1,y+16,z+39,accent)
        # Main gates face the center. Wide gradual ramp traverses the front wall.
        direction=1 if spoke else -1
        front=x+direction*46
        self.box(front-2,y+1,z-6,front+2,y+10,z+6,'air')
        for step in range(45):
            xx=front+direction*step;h=max(69,y-step//2)
            self.box(xx,h-2,z-5,xx,h,z+5,accent);self.box(xx,h+1,z-5,xx,h+10,z+5,'air')
        self.hollow(x-19,y+1,z-21,x+19,y+19,z+21,accent);self.box(x-17,y+1,z-19,x+17,y+18,z+19,'air')
        self.box(x-6,y+1,z-23,x+6,y+11,z+23,'air')
        for xx in (-13,13):
            for zz in (-15,15):self.box(x+xx,y+1,z+zz,x+xx,y+17,z+zz,'obsidian')
        for zz in (-26,26):
            self.box(x-25,y,z+zz,x+25,y,z+zz,'sea_lantern')
        # Breach lanes and crystal-safe obsidian cover.
        for xx in (-27,-9,9,27):
            self.box(x+xx,y+1,z+25,x+xx+2,y+4,z+27,'obsidian')
