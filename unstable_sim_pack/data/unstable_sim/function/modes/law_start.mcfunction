# Start the Law Siege: leftover bots are cleared, hub players become
# defenders at Law HQ with the defender kit, wave 1 queues up.
function unstable_sim:vexbot/clear_all
scoreboard players set #usim_mode usim_mode 1
scoreboard players set #wave_number usim_wave 1
scoreboard players set #spawn_queue usim_wave 20
scoreboard players set #spawn_slot usim_wave 0
scoreboard players set #bots_alive usim_wave 0
scoreboard players set #match_timer usim_timer 36000
execute as @a[tag=usim_lobby] run tag @s add usim_in_match
execute as @a[tag=usim_lobby] run tag @s remove usim_lobby
execute as @a[tag=usim_in_match] run team join usim_defenders @s
execute as @a[tag=usim_in_match] run tp @s 150 62 10
execute as @a[tag=usim_in_match] run loot give @s loot unstable_sim:kit_defender
execute as @a[tag=usim_in_match] run function unstable_sim:orbitals/give_rods
function unstable_sim:vexbot/spawn_ally_hero
bossbar set unstable_sim:main visible true
execute as @a[tag=usim_in_match] at @s run playsound minecraft:entity.wither.spawn master @s ~ ~ ~ 0.7 1
title @a[tag=usim_in_match] title {"text":"LAW SIEGE"}
title @a[tag=usim_in_match] subtitle {"text":"Wave 1 incoming"}
execute if score #vexbot_profile usim_cfg matches 1..2 as @a[tag=usim_in_match] run title @s actionbar {"text":"VexBot template empty - set #vexbot_profile to 3 for vanilla bots"}
