# VexBot adapters. Profile values live on #vexbot_profile usim_cfg:
# 1 = default vexbot command set, 2 = legacy vexbot command set, 3 = vanilla fallback mobs.
# Swap the commented template lines below for your VexBot build syntax; the pack logic never changes.
# Profile 1 template (adapt to your VexBot build):
# execute if score #vexbot_profile usim_cfg matches 1 run vexbot spawn zombie at 115 66 -45 tag usim_bot kit diamond
# Profile 2 template (legacy command name):
# execute if score #vexbot_profile usim_cfg matches 2 run vexbotLegacy spawn zombie at 115 66 -45 tag usim_bot kit diamond
execute if score #vexbot_profile usim_cfg matches 3 run summon minecraft:zombie 115 66 -45 {Tags:["usim_bot","usim_vanguard"],Persistence:1b,CustomName:'{"text":"Vanguard"}',CustomNameVisible:1b,ArmorItems:[{},{},{id:"minecraft:diamond_chestplate",count:1},{}],HandItems:[{id:"minecraft:diamond_sword",count:1},{id:"minecraft:shield",count:1}]}
execute if score #vexbot_profile usim_cfg matches 3 positioned 115 66 -45 as @e[type=minecraft:zombie,tag=usim_vanguard,sort=nearest,limit=1,distance=..6] run team join usim_bots @s
