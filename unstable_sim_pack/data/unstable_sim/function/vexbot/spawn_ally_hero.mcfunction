# VexBot adapters. Profile values live on #vexbot_profile usim_cfg:
# 1 = default vexbot command set, 2 = legacy vexbot command set, 3 = vanilla fallback mobs.
# Swap the commented template lines below for your VexBot build syntax; the pack logic never changes.
# Profile 1 template (adapt to your VexBot build):
# execute if score #vexbot_profile usim_cfg matches 1 run vexbot spawn vindicator at 150 66 -20 tag usim_bot name Hero
# Profile 2 template (legacy command name):
# execute if score #vexbot_profile usim_cfg matches 2 run vexbotLegacy spawn vindicator at 150 66 -20 tag usim_bot name Hero
execute if score #vexbot_profile usim_cfg matches 3 run summon minecraft:vindicator 150 66 -20 {Tags:["usim_bot","usim_ally_hero"],Persistence:1b,CustomName:'{"text":"Hero"}',CustomNameVisible:1b,ArmorItems:[{},{},{id:"minecraft:diamond_chestplate",count:1},{}],HandItems:[{id:"minecraft:diamond_sword",count:1},{id:"minecraft:shield",count:1}]}
execute if score #vexbot_profile usim_cfg matches 3 positioned 150 66 -20 as @e[type=minecraft:vindicator,tag=usim_ally_hero,sort=nearest,limit=1,distance=..6] run team join usim_heroes @s
