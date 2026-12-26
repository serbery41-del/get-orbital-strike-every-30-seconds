# VexBot adapters. Profile values live on #vexbot_profile usim_cfg:
# 1 = default vexbot command set, 2 = legacy vexbot command set, 3 = vanilla fallback mobs.
# Swap the commented template lines below for your VexBot build syntax; the pack logic never changes.
# Profile 1 template (adapt to your VexBot build):
# execute if score #vexbot_profile usim_cfg matches 1 run vexbot spawn wither_skeleton at 190 66 45 tag usim_bot kit netherite_mace
# Profile 2 template (legacy command name):
# execute if score #vexbot_profile usim_cfg matches 2 run vexbotLegacy spawn wither_skeleton at 190 66 45 tag usim_bot kit netherite_mace
execute if score #vexbot_profile usim_cfg matches 3 run summon minecraft:wither_skeleton 190 66 45 {Tags:["usim_bot","usim_legion"],Persistence:1b,CustomName:'{"text":"Legion"}',CustomNameVisible:1b,ArmorItems:[{},{},{id:"minecraft:netherite_chestplate",count:1},{}],HandItems:[{id:"minecraft:mace",count:1},{id:"minecraft:shield",count:1}]}
execute if score #vexbot_profile usim_cfg matches 3 positioned 190 66 45 as @e[type=minecraft:wither_skeleton,tag=usim_legion,sort=nearest,limit=1,distance=..6] run team join usim_bots @s
