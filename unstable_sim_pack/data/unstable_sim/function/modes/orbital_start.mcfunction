# Start Orbital Defense: defenders hold the core while raiders push in
# from two island corners. Leftover bots are cleared first.
function unstable_sim:vexbot/clear_all
scoreboard players set #usim_mode usim_mode 2
scoreboard players operation #core_hp usim_core_hp = #core_max_hp usim_cfg
scoreboard players set #wave_number usim_wave 1
scoreboard players set #spawn_queue usim_wave 12
scoreboard players set #spawn_slot usim_wave 0
scoreboard players set #bots_alive usim_wave 0
scoreboard players set #match_timer usim_timer 12000
execute as @a[tag=usim_lobby] run tag @s add usim_in_match
execute as @a[tag=usim_lobby] run tag @s remove usim_lobby
execute as @a[tag=usim_in_match] run team join usim_defenders @s
execute as @a[tag=usim_in_match] run tp @s -125 62 10
execute as @a[tag=usim_in_match] run loot give @s loot unstable_sim:kit_defender
execute as @a[tag=usim_in_match] run function unstable_sim:orbitals/give_rods
bossbar set unstable_sim:orbital visible true
execute as @a[tag=usim_in_match] at @s run playsound minecraft:block.beacon.activate master @s ~ ~ ~ 1 1
title @a[tag=usim_in_match] title {"text":"ORBITAL DEFENSE"}
title @a[tag=usim_in_match] subtitle {"text":"Hold the core"}
execute if score #vexbot_profile usim_cfg matches 1..2 as @a[tag=usim_in_match] run title @s actionbar {"text":"VexBot template empty - set #vexbot_profile to 3 for vanilla bots"}
