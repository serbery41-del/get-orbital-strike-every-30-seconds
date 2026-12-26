# Clean abort for every mode: clear bots and debris, hide bars, send players to the hub.
scoreboard players set #usim_mode usim_mode 0
scoreboard players set #spawn_queue usim_wave 0
scoreboard players set #spawn_batch usim_wave 0
scoreboard players set #spawn_slot usim_wave 0
scoreboard players set #bots_alive usim_wave 0
scoreboard players set #wave_number usim_wave 1
scoreboard players set #match_timer usim_timer 0
function unstable_sim:vexbot/clear_all
function unstable_sim:arena/cleanup_entities
bossbar set unstable_sim:main visible false
bossbar set unstable_sim:orbital visible false
execute as @a[tag=usim_in_match] run function unstable_sim:hub/lobby
