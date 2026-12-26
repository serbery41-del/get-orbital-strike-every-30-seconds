# Dispatch rollback for the active mode, then sweep loose debris.
scoreboard players set @s reset_arena 0
scoreboard players enable @s reset_arena
execute if score #usim_mode usim_mode matches 1 run function unstable_sim:arena/reset_law
execute if score #usim_mode usim_mode matches 2 run function unstable_sim:arena/reset_orbital
# Duel and Hunt share the duel arena box: backup at z -400..-300 restores z 100..200.
execute if score #usim_mode usim_mode matches 3.. run clone -50 60 -400 50 90 -350 -50 60 100 replace
execute if score #usim_mode usim_mode matches 3.. run clone -50 60 -349 50 90 -300 -50 60 151 replace
function unstable_sim:arena/cleanup_entities
title @s actionbar {"text":"Arena reset"}
