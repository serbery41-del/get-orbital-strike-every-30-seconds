# Hunt assassin: invisible husk in netherite. Husks do not burn in the
# day-locked duel arena. The old spawn point sat inside the arena wall;
# this one is open floor just inside it. Bot maintenance keeps the
# invisibility topped up and leaves a faint soul-particle trail.
# Profile values live on #vexbot_profile usim_cfg: 1 = vexbot templates
# below, 2 = legacy vexbot templates, 3 = vanilla fallback (default).
# Profile 1 template (adapt to your VexBot build, keep every bot tag):
# execute if score #vexbot_profile usim_cfg matches 1 run vexbot spawn husk at 0 61 185 tags usim_bot,usim_assassin,usim_new_bot kit netherite_invis
# Profile 2 template (legacy command name):
# execute if score #vexbot_profile usim_cfg matches 2 run vexbotLegacy spawn husk at 0 61 185 tags usim_bot,usim_assassin,usim_new_bot kit netherite_invis
execute if score #vexbot_profile usim_cfg matches 3 run summon minecraft:husk 0 61 185 {Tags:["usim_bot","usim_assassin","usim_new_bot"],PersistenceRequired:1b,CanPickUpLoot:0b,CustomName:{text:"Assassin"},CustomNameVisible:0b,Health:45f,attributes:[{id:"minecraft:max_health",base:45},{id:"minecraft:movement_speed",base:0.36},{id:"minecraft:attack_damage",base:8},{id:"minecraft:follow_range",base:64}],equipment:{head:{id:"minecraft:netherite_helmet",count:1},chest:{id:"minecraft:netherite_chestplate",count:1},legs:{id:"minecraft:netherite_leggings",count:1},feet:{id:"minecraft:netherite_boots",count:1},mainhand:{id:"minecraft:netherite_sword",count:1},offhand:{id:"minecraft:shield",count:1}},DeathLootTable:"minecraft:empty"}
execute if score #vexbot_profile usim_cfg matches 3 as @e[type=minecraft:husk,tag=usim_new_bot,limit=1] run team join usim_bots @s
execute if score #vexbot_profile usim_cfg matches 3 as @e[type=minecraft:husk,tag=usim_new_bot,limit=1] run effect give @s minecraft:invisibility 999999 0 true
execute if score #vexbot_profile usim_cfg matches 3 as @e[type=minecraft:husk,tag=usim_new_bot,limit=1] run tag @s remove usim_new_bot
