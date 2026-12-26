# Restore the caller kit from the loot table, gated by the regear cooldown.
scoreboard players set @s regear 0
scoreboard players enable @s regear
execute if score @s usim_cd_regear matches 1.. run playsound minecraft:block.note_block.bass master @s ~ ~ ~ 1 0.8
execute if score @s usim_cd_regear matches 1.. run title @s actionbar {"text":"Regear recharging"}
execute if score @s usim_cd_regear matches ..0 run clear @s
execute if score @s usim_cd_regear matches ..0 run loot give @s loot unstable_sim:kit_unstable
execute if score @s usim_cd_regear matches ..0 run playsound minecraft:entity.player.levelup master @s ~ ~ ~ 1 1.2
execute if score @s usim_cd_regear matches ..0 run scoreboard players operation @s usim_cd_regear = #regear_cd_ticks usim_cfg
