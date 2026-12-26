# Three burst markers down the aim line. Strike handler. The trigger resets first; hub tag and cooldown gate everything after.
scoreboard players set @s wither_cannon 0
scoreboard players enable @s wither_cannon
execute if entity @s[tag=usim_lobby] run playsound minecraft:block.note_block.bass master @s ~ ~ ~ 1 0.7
execute if entity @s[tag=usim_lobby] run title @s actionbar {"text":"Orbitals are locked in the hub"}
execute if score @s usim_cd_wither matches 1.. run playsound minecraft:block.note_block.bass master @s ~ ~ ~ 1 0.9
execute if score @s usim_cd_wither matches 1.. run title @s actionbar {"text":"Orbital recharging"}
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] anchored eyes positioned ^ ^1 ^3 run summon minecraft:marker ~ ~ ~ {Tags:["usim_strike_marker","usim_new_marker"]}
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_kind 4
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_fuse 4
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] run tag @e[type=minecraft:marker,tag=usim_new_marker,limit=1,sort=nearest,distance=..48] remove usim_new_marker
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] anchored eyes positioned ^ ^1 ^6 run summon minecraft:marker ~ ~ ~ {Tags:["usim_strike_marker","usim_new_marker"]}
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_kind 4
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_fuse 10
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] run tag @e[type=minecraft:marker,tag=usim_new_marker,limit=1,sort=nearest,distance=..48] remove usim_new_marker
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] anchored eyes positioned ^ ^1 ^9 run summon minecraft:marker ~ ~ ~ {Tags:["usim_strike_marker","usim_new_marker"]}
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_kind 4
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] as @e[type=minecraft:marker,tag=usim_new_marker,sort=nearest,limit=1,distance=..48] run scoreboard players set @s usim_fuse 16
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] run tag @e[type=minecraft:marker,tag=usim_new_marker,limit=1,sort=nearest,distance=..48] remove usim_new_marker
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] anchored eyes positioned ^ ^1 ^2 run playsound minecraft:entity.wither.shoot master @a[distance=..32] ~ ~ ~ 1 1.1
execute if score @s usim_cd_wither matches ..0 if entity @s[tag=!usim_lobby] run scoreboard players operation @s usim_cd_wither = #wither_cd_ticks usim_cfg
