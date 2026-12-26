# Advance the siege. Wave 2 queues 30 bots, wave 3 queues 45, wave 4+ queues 60.
scoreboard players set @s wave_next 0
scoreboard players enable @s wave_next
execute unless score #usim_mode usim_mode matches 1 run playsound minecraft:block.note_block.bass master @s ~ ~ ~ 1 0.8
execute unless score #usim_mode usim_mode matches 1 run title @s actionbar {"text":"Wave advance needs an active Law Siege"}
execute if score #usim_mode usim_mode matches 1 run scoreboard players add #wave_number usim_wave 1
execute if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 2 run scoreboard players set #spawn_queue usim_wave 30
execute if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 3 run scoreboard players set #spawn_queue usim_wave 45
execute if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 4.. run scoreboard players set #spawn_queue usim_wave 60
execute if score #usim_mode usim_mode matches 1 as @a[tag=usim_in_match] at @s run playsound minecraft:entity.ravager.roar master @s ~ ~ ~ 1 1
title @a[tag=usim_in_match] title {"text":"NEW WAVE"}
