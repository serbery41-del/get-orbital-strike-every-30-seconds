# Advance the siege. Waves add to the queue (20/30/45/60 by wave) instead
# of replacing it, advancing stops at the final wave, and spamming the
# trigger can never inflate the queue or skip the new-wave title logic.
scoreboard players set @s wave_next 0
scoreboard players enable @s wave_next
scoreboard players set #wave_was_final usim_wave 0
scoreboard players set #wave_advanced usim_wave 0
execute if score #wave_number usim_wave matches 4.. run scoreboard players set #wave_was_final usim_wave 1
execute unless score #usim_mode usim_mode matches 1 run playsound minecraft:block.note_block.bass master @s ~ ~ ~ 1 0.8
execute unless score #usim_mode usim_mode matches 1 run title @s actionbar {"text":"Wave advance needs an active Law Siege"}
execute if score #usim_mode usim_mode matches 1 if score #wave_was_final usim_wave matches 1 run title @s actionbar {"text":"Final wave already running"}
execute if score #usim_mode usim_mode matches 1 unless score #wave_was_final usim_wave matches 1 run scoreboard players add #wave_number usim_wave 1
execute if score #usim_mode usim_mode matches 1 unless score #wave_was_final usim_wave matches 1 run scoreboard players set #wave_advanced usim_wave 1
execute if score #wave_advanced usim_wave matches 1 if score #wave_number usim_wave matches 2 run scoreboard players add #spawn_queue usim_wave 30
execute if score #wave_advanced usim_wave matches 1 if score #wave_number usim_wave matches 3 run scoreboard players add #spawn_queue usim_wave 45
execute if score #wave_advanced usim_wave matches 1 if score #wave_number usim_wave matches 4.. run scoreboard players add #spawn_queue usim_wave 60
execute if score #wave_advanced usim_wave matches 1 as @a[tag=usim_in_match] at @s run playsound minecraft:entity.ravager.roar master @s ~ ~ ~ 1 1
execute if score #wave_advanced usim_wave matches 1 run title @a[tag=usim_in_match] title {"text":"NEW WAVE"}
