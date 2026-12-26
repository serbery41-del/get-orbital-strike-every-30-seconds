# VexBot adapters. Profile values live on #vexbot_profile usim_cfg:
# 1 = default vexbot command set, 2 = legacy vexbot command set, 3 = vanilla fallback mobs.
# Swap the commented template lines below for your VexBot build syntax; the pack logic never changes.
# Profile 1 template (adapt to your VexBot build):
# execute if score #vexbot_profile usim_cfg matches 1 run vexbot spawn zombie at 0 66 190 tag usim_bot kit netherite_invis
# Profile 2 template (legacy command name):
# execute if score #vexbot_profile usim_cfg matches 2 run vexbotLegacy spawn zombie at 0 66 190 tag usim_bot kit netherite_invis
execute if score #vexbot_profile usim_cfg matches 3 run summon minecraft:zombie 0 66 190 {Tags:["usim_bot","usim_assassin"],Persistence:1b,CustomName:'{"text":"Assassin"}',CustomNameVisible:1b,ArmorItems:[{},{},{id:"minecraft:netherite_chestplate",count:1},{}],HandItems:[{id:"minecraft:netherite_sword",count:1},{}]}
execute if score #vexbot_profile usim_cfg matches 3 positioned 0 66 190 as @e[type=minecraft:zombie,tag=usim_assassin,sort=nearest,limit=1,distance=..6] run team join usim_bots @s
execute if score #vexbot_profile usim_cfg matches 3 positioned 0 66 190 as @e[type=minecraft:zombie,tag=usim_assassin,sort=nearest,limit=1,distance=..6] run effect give @s minecraft:invisibility 999999 0 true
