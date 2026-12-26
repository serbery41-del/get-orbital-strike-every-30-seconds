# Start Orbital Defense: defenders hold the core on the End Island platform.
scoreboard players set #usim_mode usim_mode 2
scoreboard players operation #core_hp usim_core_hp = #core_max_hp usim_cfg
scoreboard players set #match_timer usim_timer 12000
execute as @a[tag=usim_lobby] run tag @s add usim_in_match
execute as @a[tag=usim_lobby] run tag @s remove usim_lobby
execute as @a[tag=usim_in_match] run team join usim_defenders @s
execute as @a[tag=usim_in_match] run tp @s -125 66 10
execute as @a[tag=usim_in_match] run function unstable_sim:orbitals/give_rods
bossbar set unstable_sim:orbital visible true
execute as @a[tag=usim_in_match] at @s run playsound minecraft:block.beacon.activate master @s ~ ~ ~ 1 1
title @a[tag=usim_in_match] title {"text":"ORBITAL DEFENSE"}
title @a[tag=usim_in_match] subtitle {"text":"Hold the core"}
