# Three triangle markers with staggered fuses. Strike handler. The trigger resets first; hub tag and cooldown gate everything after.
scoreboard players set @s nuke_3 0
scoreboard players enable @s nuke_3
execute if entity @s[tag=usim_lobby] run playsound minecraft:block.note_block.bass master @s ~ ~ ~ 1 0.7
execute if entity @s[tag=usim_lobby] run title @s actionbar {"text":"Orbitals are locked in the hub"}
execute if score @s usim_cd_nuke matches 1.. run playsound minecraft:block.note_block.bass master @s ~ ~ ~ 1 0.9
execute if score @s usim_cd_nuke matches 1.. run title @s actionbar {"text":"Orbital recharging"}
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] anchored eyes positioned ^ ^1 ^12 positioned ~8 ~ ~ run summon minecraft:marker ~ ~ ~ {Tags:["usim_strike_marker","usim_new_marker"]}
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_kind 2
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_fuse 50
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] run tag @e[type=minecraft:marker,tag=usim_new_marker,limit=1,sort=nearest,distance=..48] remove usim_new_marker
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] anchored eyes positioned ^ ^1 ^12 positioned ~-4 ~ ~7 run summon minecraft:marker ~ ~ ~ {Tags:["usim_strike_marker","usim_new_marker"]}
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_kind 2
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_fuse 65
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] run tag @e[type=minecraft:marker,tag=usim_new_marker,limit=1,sort=nearest,distance=..48] remove usim_new_marker
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] anchored eyes positioned ^ ^1 ^12 positioned ~-4 ~ ~-7 run summon minecraft:marker ~ ~ ~ {Tags:["usim_strike_marker","usim_new_marker"]}
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_kind 2
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_fuse 80
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] run tag @e[type=minecraft:marker,tag=usim_new_marker,limit=1,sort=nearest,distance=..48] remove usim_new_marker
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] anchored eyes positioned ^ ^1 ^2 run playsound minecraft:entity.wither.shoot master @a[distance=..32] ~ ~ ~ 1 1.1
execute if score @s usim_cd_nuke matches ..0 if entity @s[tag=!usim_lobby] run scoreboard players operation @s usim_cd_nuke = #nuke_cd_ticks usim_cfg
