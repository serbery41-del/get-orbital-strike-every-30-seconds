# Called when a strike lands on the core side: core loses 5 integrity, zero means breach.
execute if score #usim_mode usim_mode matches 2 run scoreboard players remove #core_hp usim_core_hp 5
execute if score #usim_mode usim_mode matches 2 as @a[tag=usim_in_match] at @s run playsound minecraft:entity.wither.hurt master @s ~ ~ ~ 1 0.8
execute if score #usim_mode usim_mode matches 2 if score #core_hp usim_core_hp matches ..0 run function unstable_sim:modes/orbital_victory
