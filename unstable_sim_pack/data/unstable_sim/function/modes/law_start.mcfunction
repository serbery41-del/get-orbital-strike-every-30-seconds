# Start the Law Siege: hub players become defenders at Law HQ, wave 1 queues up.
scoreboard players set #usim_mode usim_mode 1
scoreboard players set #wave_number usim_wave 1
scoreboard players set #spawn_queue usim_wave 20
scoreboard players set #match_timer usim_timer 36000
execute as @a[tag=usim_lobby] run tag @s add usim_in_match
execute as @a[tag=usim_lobby] run tag @s remove usim_lobby
execute as @a[tag=usim_in_match] run team join usim_defenders @s
execute as @a[tag=usim_in_match] run tp @s 150 66 10
execute as @a[tag=usim_in_match] run function unstable_sim:orbitals/give_rods
function unstable_sim:vexbot/spawn_ally_hero
bossbar set unstable_sim:main visible true
execute as @a[tag=usim_in_match] at @s run playsound minecraft:entity.wither.spawn master @s ~ ~ ~ 0.7 1
title @a[tag=usim_in_match] title {"text":"LAW SIEGE"}
title @a[tag=usim_in_match] subtitle {"text":"Wave 1 incoming"}
