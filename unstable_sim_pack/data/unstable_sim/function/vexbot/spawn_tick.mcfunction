# Pop at most two bots from the queue this tick. Batch is taken from the queue,
# clamped to the per-tick cap, then the queue itself is drained by the same amount.
execute if score #spawn_queue usim_wave matches 1.. run scoreboard players operation #spawn_batch usim_wave = #spawn_queue usim_wave
execute if score #spawn_batch usim_wave matches 3.. run scoreboard players set #spawn_batch usim_wave 2
execute if score #spawn_queue usim_wave matches 1.. run scoreboard players operation #spawn_queue usim_wave -= #bots_per_tick usim_cfg
execute if score #spawn_queue usim_wave matches ..-1 run scoreboard players set #spawn_queue usim_wave 0
# First spawn of this tick.
execute if score #spawn_batch usim_wave matches 1.. if score #wave_number usim_wave matches 1 run function unstable_sim:vexbot/spawn_vanguard
execute if score #spawn_batch usim_wave matches 1.. if score #wave_number usim_wave matches 2.. run function unstable_sim:vexbot/spawn_legion
execute if score #spawn_batch usim_wave matches 1.. if score #wave_number usim_wave matches ..0 run function unstable_sim:vexbot/spawn_vanguard
scoreboard players remove #spawn_batch usim_wave 1
# Second spawn of this tick (batch cap is two).
execute if score #spawn_batch usim_wave matches 1.. if score #wave_number usim_wave matches 1 run function unstable_sim:vexbot/spawn_vanguard
execute if score #spawn_batch usim_wave matches 1.. if score #wave_number usim_wave matches 2.. run function unstable_sim:vexbot/spawn_legion
execute if score #spawn_batch usim_wave matches 1.. if score #wave_number usim_wave matches ..0 run function unstable_sim:vexbot/spawn_vanguard
scoreboard players remove #spawn_batch usim_wave 1
