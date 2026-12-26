# Start a 1v1 duel in the duel arena. First player red team, second player aqua team.
function unstable_sim:vexbot/clear_all
scoreboard players set #usim_mode usim_mode 3
scoreboard players set #spawn_queue usim_wave 0
scoreboard players set #spawn_slot usim_wave 0
scoreboard players set #bots_alive usim_wave 0
scoreboard players set #match_timer usim_timer 6000
execute as @a[tag=usim_lobby] run tag @s add usim_in_match
execute as @a[tag=usim_lobby] run tag @s remove usim_lobby
execute as @a[tag=usim_in_match,limit=1] run team join usim_attackers @s
execute as @a[tag=usim_in_match,sort=furthest,limit=1] run team join usim_defenders @s
execute as @a[tag=usim_in_match] run tp @s 0 62 150
execute as @a[tag=usim_in_match,limit=1] run tp @s -25 62 150
execute as @a[tag=usim_in_match,sort=furthest,limit=1] run tp @s 25 62 150
execute as @a[tag=usim_in_match] run loot give @s loot unstable_sim:kit_duel
execute as @a[tag=usim_in_match] run function unstable_sim:orbitals/give_rods
execute as @a[tag=usim_in_match] at @s run playsound minecraft:entity.player.levelup master @s ~ ~ ~ 1 1.2
title @a[tag=usim_in_match] title {"text":"DUEL"}
title @a[tag=usim_in_match] subtitle {"text":"First to fall loses"}
