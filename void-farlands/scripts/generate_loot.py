#!/usr/bin/env python3
"""Balanced themed chest tables. Each has 70+ distinct possible vanilla rewards.
Common rolls never include precious gear; one separately weighted rare roll per chest.
"""
import json
from generate_capital_loot import generate as generate_capital_loot
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]/'src/main/resources/data/voidfarlands/loot_table/chests'
COMMON='iron_ingot copper_ingot gold_nugget iron_nugget coal charcoal lapis_lazuli redstone quartz amethyst_shard flint leather string feather bone gunpowder glowstone_dust slime_ball ink_sac glow_ink_sac paper book glass_bottle stick torch soul_torch lantern soul_lantern arrow spectral_arrow cooked_beef cooked_porkchop cooked_chicken baked_potato bread carrot golden_carrot honey_bottle dried_kelp apple wheat pumpkin_seeds melon_seeds beetroot_seeds oak_sapling spruce_sapling birch_sapling bamboo sugar_cane cactus kelp brown_mushroom red_mushroom cobblestone deepslate tuff calcite blackstone basalt obsidian crying_obsidian end_stone purpur_block prismarine_shard prismarine_crystals sea_lantern iron_chain ladder scaffolding chest barrel compass map clock spyglass shears brush bucket lead name_tag experience_bottle firework_rocket ender_pearl'.split()
SINGLES=set('lantern soul_lantern compass map clock spyglass shears brush bucket lead name_tag chest barrel honey_bottle'.split())
def item(name,weight=5,count=True):
    e={'type':'minecraft:item','name':'minecraft:'+name,'weight':weight}
    if count and name not in SINGLES:
        limit=2 if name in {'obsidian','crying_obsidian','sea_lantern','experience_bottle','ender_pearl'} else 6
        e['functions']=[{'function':'minecraft:set_count','count':{'type':'minecraft:uniform','min':1,'max':limit}}]
    return e

def generate():
    generate_capital_loot()
    ROOT.mkdir(parents=True,exist_ok=True)
    themes={
      'farlands_monolith':{'arrow','spectral_arrow','iron_ingot','cooked_beef','torch','flint'},
      'farlands_spire':{'quartz','gold_nugget','blackstone','basalt','glowstone_dust','soul_torch'},
      'void_sanctum':{'amethyst_shard','purpur_block','end_stone','prismarine_crystals','experience_bottle'},
      'loot_vault':{'paper','book','ink_sac','glow_ink_sac','lapis_lazuli','experience_bottle'},
      'ruined_bridge':{'scaffolding','ladder','lead','cooked_chicken','firework_rocket','torch'},
      'suspended_monolith':{'obsidian','crying_obsidian','amethyst_shard','redstone','glowstone_dust'},
      'reality_surge':{'golden_carrot','experience_bottle','spectral_arrow','iron_ingot','amethyst_shard'},
      'cartographer_cache':{'compass','map','paper','spyglass','clock','cooked_beef'}
    }
    for theme,favored in themes.items():
        entries=[item(n,14 if n in favored else (1 if n=='ender_pearl' else 4)) for n in COMMON]
        uncommon=[item(n,w,False) for n,w in [('iron_sword',6),('iron_pickaxe',6),('iron_spear',6),('iron_boots',5),('bow',6),('crossbow',4),('shield',6),('saddle',3),('diamond',3),('emerald',5),('gold_ingot',5),('golden_apple',2)]]
        enchanted=item('book',5,False);enchanted['functions']=[{'function':'minecraft:enchant_randomly','options':['minecraft:unbreaking','minecraft:efficiency','minecraft:sharpness','minecraft:protection','minecraft:feather_falling','minecraft:lunge']}]
        rare=[{'type':'minecraft:empty','weight':185},enchanted,item('diamond_spear',3,False),item('diamond_pickaxe',3,False),item('netherite_upgrade_smithing_template',1,False)]
        # One extremely rare spear outcome; no Elytra, bulk diamonds or full Netherite sets.
        rare.append(item('netherite_spear',1,False))
        pools=[{'rolls':{'type':'minecraft:uniform','min':2,'max':4},'entries':entries},
               {'rolls':1,'entries':[{'type':'minecraft:empty','weight':50}]+uncommon},
               {'rolls':1,'entries':rare}]
        if theme not in {'cartographer_cache','reality_surge'}:
            pools.append({'rolls':1,'entries':[{'type':'minecraft:empty','weight':39},{'type':'minecraft:loot_table','value':'voidfarlands:chests/cartographer_cache','weight':1}]})
        if theme=='loot_vault': rare[1]['functions'][0]['options']+=['minecraft:mending']
        if theme=='cartographer_cache': pools.append({'rolls':1,'entries':[item('compass',1,False),item('map',1,False)]})
        if theme=='reality_surge': pools.append({'rolls':1,'entries':[item('experience_bottle',1),item('golden_carrot',1),item('amethyst_shard',1)]})
        (ROOT/(theme+'.json')).write_text(json.dumps({'type':'minecraft:chest','pools':pools},indent=2)+'\n')
    # Compatibility aliases for unopened old-version chests; new templates use individual tables.
    for alias,target in [('farlands','farlands_monolith'),('void_vault','loot_vault')]:
        (ROOT/(alias+'.json')).write_text(json.dumps({'type':'minecraft:chest','pools':[{'rolls':1,'entries':[{'type':'minecraft:loot_table','value':'voidfarlands:chests/'+target}]}]},indent=2)+'\n')
    print('Generated',len(themes),'themed tables,',len(COMMON),'common outcomes each, plus uncommon/rare pools')
if __name__=='__main__':generate()
