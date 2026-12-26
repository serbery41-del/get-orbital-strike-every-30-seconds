# Pop bots from the queue this tick. The batch is the queue clamped by
# #bots_per_tick (hard cap 2) and held while #max_bots_alive enemies are
# already alive, so waves trickle in instead of piling onto one block.
# The queue is drained by exactly the batch that was taken.
execute store result score #bots_alive usim_wave if entity @e[tag=usim_bot_enemy]
scoreboard players set #spawn_batch usim_wave 0
execute if score #bots_alive usim_wave < #max_bots_alive usim_cfg run scoreboard players operation #spawn_batch usim_wave = #spawn_queue usim_wave
execute if score #spawn_batch usim_wave matches 1.. if score #spawn_batch usim_wave > #bots_per_tick usim_cfg run scoreboard players operation #spawn_batch usim_wave = #bots_per_tick usim_cfg
execute if score #spawn_batch usim_wave matches 3.. run scoreboard players set #spawn_batch usim_wave 2
execute if score #spawn_batch usim_wave matches ..0 run scoreboard players set #spawn_batch usim_wave 0
execute if score #spawn_batch usim_wave matches 1.. run scoreboard players operation #spawn_queue usim_wave -= #spawn_batch usim_wave
# First spawn of this tick. Orbital Defense drains into its own gates;
# Law waves mix mostly legion with a vanguard every eighth slot from
# wave 2 on, so late waves are not one identical mob sixty times.
execute if score #spawn_batch usim_wave matches 1.. if score #usim_mode usim_mode matches 2 run function unstable_sim:vexbot/spawn_orbital
execute if score #spawn_batch usim_wave matches 1.. if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 1 run function unstable_sim:vexbot/spawn_vanguard
execute if score #spawn_batch usim_wave matches 1.. if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 2.. if score #spawn_slot usim_wave matches 6..7 run function unstable_sim:vexbot/spawn_vanguard
execute if score #spawn_batch usim_wave matches 1.. if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 2.. unless score #spawn_slot usim_wave matches 6..7 run function unstable_sim:vexbot/spawn_legion
execute if score #spawn_batch usim_wave matches 1.. if score #wave_number usim_wave matches ..0 run function unstable_sim:vexbot/spawn_vanguard
scoreboard players remove #spawn_batch usim_wave 1
# Second spawn of this tick (batch cap is two).
execute if score #spawn_batch usim_wave matches 1.. if score #usim_mode usim_mode matches 2 run function unstable_sim:vexbot/spawn_orbital
execute if score #spawn_batch usim_wave matches 1.. if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 1 run function unstable_sim:vexbot/spawn_vanguard
execute if score #spawn_batch usim_wave matches 1.. if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 2.. if score #spawn_slot usim_wave matches 6..7 run function unstable_sim:vexbot/spawn_vanguard
execute if score #spawn_batch usim_wave matches 1.. if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 2.. unless score #spawn_slot usim_wave matches 6..7 run function unstable_sim:vexbot/spawn_legion
execute if score #spawn_batch usim_wave matches 1.. if score #wave_number usim_wave matches ..0 run function unstable_sim:vexbot/spawn_vanguard
scoreboard players remove #spawn_batch usim_wave 1
