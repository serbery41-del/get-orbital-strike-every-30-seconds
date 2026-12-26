# Hand the caller the four Orbital Rods and clear orbital cooldowns.
scoreboard players set @s usim_cd_nuke 0
scoreboard players set @s usim_cd_stab 0
scoreboard players set @s usim_cd_wither 0
give @s minecraft:stick[item_name={"text":"Orbital Rod"},custom_name={"text":"Orbital Rod"},custom_data={usim_rod:1b,usim_kind:1},lore=[{"text":"Trigger nuke","color":"gold"}]] 1
give @s minecraft:stick[item_name={"text":"Orbital Rod"},custom_name={"text":"Orbital Rod"},custom_data={usim_rod:1b,usim_kind:2},lore=[{"text":"Trigger nuke_3","color":"gold"}]] 1
give @s minecraft:stick[item_name={"text":"Orbital Rod"},custom_name={"text":"Orbital Rod"},custom_data={usim_rod:1b,usim_kind:3},lore=[{"text":"Trigger stab","color":"gold"}]] 1
give @s minecraft:stick[item_name={"text":"Orbital Rod"},custom_name={"text":"Orbital Rod"},custom_data={usim_rod:1b,usim_kind:4},lore=[{"text":"Trigger wither_cannon","color":"gold"}]] 1
