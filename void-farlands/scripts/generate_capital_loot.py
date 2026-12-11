#!/usr/bin/env python3
"""Finite capital-only PvP rewards, with one independent exactly 1/40 enchanted-apple roll."""
import json
from pathlib import Path

def item(name,w=1,count=None,functions=None):
    e={'type':'minecraft:item','name':'minecraft:'+name,'weight':w};f=[]
    if count:f.append({'function':'minecraft:set_count','count':{'type':'minecraft:uniform','min':count[0],'max':count[1]}})
    if functions:f+=functions
    if f:e['functions']=f
    return e

def potion(kind,w,splash=False):return item('splash_potion' if splash else 'potion',w,functions=[{'function':'minecraft:set_potion','id':'minecraft:'+kind}])
def enchanted(name,w,enchants):return item(name,w,functions=[{'function':'minecraft:set_enchantments','enchantments':{'minecraft:'+k:v for k,v in enchants.items()}}])
def generate():
    pools=[
        {'rolls':{'type':'minecraft:uniform','min':2,'max':3},'entries':[
            item('golden_apple',12,(1,3)),item('golden_carrot',8,(4,10)),item('cooked_beef',6,(8,16)),
            item('arrow',8,(16,32)),item('spectral_arrow',4,(8,16)),item('ender_pearl',5,(2,4)),
            item('experience_bottle',5,(4,10)),item('obsidian',4,(4,8)),item('diamond',3,(1,3)),
            item('breeze_rod',6,(1,3)),item('wind_charge',5,(8,16))]},
        {'rolls':{'type':'minecraft:uniform','min':1,'max':2},'entries':[
            potion('strength',4),potion('long_strength',6,True),potion('strong_healing',10,True),
            potion('swiftness',6,True),potion('fire_resistance',5,True),potion('regeneration',4,True),
            potion('strong_harming',2,True)]},
        {'rolls':1,'entries':[
            enchanted('iron_sword',3,{'sharpness':3,'unbreaking':2}),
            enchanted('diamond_sword',6,{'sharpness':3,'unbreaking':2}),
            enchanted('diamond_axe',5,{'sharpness':2,'efficiency':3,'unbreaking':2}),
            enchanted('diamond_spear',5,{'lunge':1,'unbreaking':2}),
            enchanted('bow',4,{'power':3,'unbreaking':2}),enchanted('crossbow',3,{'quick_charge':2}),
            enchanted('diamond_chestplate',5,{'protection':2,'unbreaking':2}),
            enchanted('diamond_leggings',5,{'protection':2,'unbreaking':2}),
            enchanted('diamond_boots',5,{'protection':2,'feather_falling':3,'unbreaking':2}),
            enchanted('diamond_helmet',5,{'protection':2,'unbreaking':2}),item('shield',4),
            enchanted('iron_spear',2,{'unbreaking':2})]},
        {'rolls':1,'entries':[{'type':'minecraft:empty','weight':39},item('enchanted_golden_apple',1)]}
    ]
    path=Path(__file__).resolve().parents[1]/'src/main/resources/data/voidfarlands/loot_table/chests/capital_pvp.json'
    path.write_text(json.dumps({'type':'minecraft:chest','pools':pools},indent=2)+'\n')
if __name__=='__main__':generate()
