# Start the Hunt: players scatter in the duel arena while an invisible assassin spawns.
scoreboard players set #usim_mode usim_mode 4
scoreboard players set #match_timer usim_timer 10800
scoreboard players set #reveal_timer usim_timer 200
execute as @a[tag=usim_lobby] run tag @s add usim_in_match
execute as @a[tag=usim_lobby] run tag @s remove usim_lobby
execute as @a[tag=usim_in_match] run team join usim_attackers @s
execute as @a[tag=usim_in_match] run tp @s 0 66 150
execute as @a[tag=usim_in_match,limit=1] run tp @s -20 66 120
execute as @a[tag=usim_in_match,sort=furthest,limit=1] run tp @s 20 66 180
execute as @a[tag=usim_in_match] run function unstable_sim:orbitals/give_rods
function unstable_sim:vexbot/spawn_assassin
execute as @a[tag=usim_in_match] at @s run playsound minecraft:entity.warden.heartbeat master @s ~ ~ ~ 1 0.8
title @a[tag=usim_in_match] title {"text":"HUNT"}
title @a[tag=usim_in_match] subtitle {"text":"Stay hidden"}
