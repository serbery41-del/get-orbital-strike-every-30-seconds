# Ally hero for Law Siege: an iron golem guarding the defenders. A golem
# hunts undead bots on its own; the old vindicator attacked players instead.
# Profile values live on #vexbot_profile usim_cfg: 1 = vexbot templates
# below, 2 = legacy vexbot templates, 3 = vanilla fallback (default).
# Profile 1 template (adapt to your VexBot build, keep every bot tag):
# execute if score #vexbot_profile usim_cfg matches 1 run vexbot spawn iron_golem at 150 61 -20 tags usim_bot,usim_bot_ally,usim_new_bot name Hero
# Profile 2 template (legacy command name):
# execute if score #vexbot_profile usim_cfg matches 2 run vexbotLegacy spawn iron_golem at 150 61 -20 tags usim_bot,usim_bot_ally,usim_new_bot name Hero
execute if score #vexbot_profile usim_cfg matches 3 run summon minecraft:iron_golem 150 61 -20 {Tags:["usim_bot","usim_bot_ally","usim_new_bot"],PersistenceRequired:1b,CustomName:{text:"Hero"},CustomNameVisible:0b,Health:120f,attributes:[{id:"minecraft:max_health",base:120},{id:"minecraft:movement_speed",base:0.3},{id:"minecraft:attack_damage",base:12},{id:"minecraft:follow_range",base:64}]}
execute if score #vexbot_profile usim_cfg matches 3 as @e[type=minecraft:iron_golem,tag=usim_new_bot,limit=1] run team join usim_heroes @s
execute if score #vexbot_profile usim_cfg matches 3 as @e[type=minecraft:iron_golem,tag=usim_new_bot,limit=1] run tag @s remove usim_new_bot
