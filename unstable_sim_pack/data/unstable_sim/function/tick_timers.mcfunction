# Ten-tick divider drives the HUD sync.
scoreboard players add #tick_div usim_cfg 1
execute if score #tick_div usim_cfg matches 10.. run function unstable_sim:tick_hud
execute if score #tick_div usim_cfg matches 10.. run scoreboard players set #tick_div usim_cfg 0
# Per-player cooldowns tick down.
execute as @a[scores={usim_cd_regear=1..}] run scoreboard players remove @s usim_cd_regear 1
execute as @a[scores={usim_cd_nuke=1..}] run scoreboard players remove @s usim_cd_nuke 1
execute as @a[scores={usim_cd_stab=1..}] run scoreboard players remove @s usim_cd_stab 1
execute as @a[scores={usim_cd_wither=1..}] run scoreboard players remove @s usim_cd_wither 1
# Match clock.
execute if score #usim_mode usim_mode matches 1.. run scoreboard players remove #match_timer usim_timer 1
# Paced bot spawns: at most two per tick, straight from the queue.
execute if score #spawn_queue usim_wave matches 1.. run function unstable_sim:vexbot/spawn_tick
# Hunt reveal pulse: every 10 seconds the hunters glow briefly.
execute if score #usim_mode usim_mode matches 4 run scoreboard players remove #reveal_timer usim_timer 1
execute if score #usim_mode usim_mode matches 4 if score #reveal_timer usim_timer matches ..0 run effect give @a[tag=usim_in_match] minecraft:glowing 10 0 true
execute if score #usim_mode usim_mode matches 4 if score #reveal_timer usim_timer matches ..0 run playsound minecraft:entity.warden.heartbeat master @a[tag=usim_in_match] ~ ~ ~ 1 1
execute if score #usim_mode usim_mode matches 4 if score #reveal_timer usim_timer matches ..0 run scoreboard players set #reveal_timer usim_timer 200
# Law Siege ends in victory once the final wave queue is empty and no bots remain.
execute if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 3.. if score #spawn_queue usim_wave matches 0 unless entity @e[type=minecraft:zombie,tag=usim_bot] unless entity @e[type=minecraft:wither_skeleton,tag=usim_bot] unless entity @e[type=minecraft:vindicator,tag=usim_bot] run function unstable_sim:modes/law_victory
# Hard timeout returns everyone to the hub.
execute if score #match_timer usim_timer matches ..0 if score #usim_mode usim_mode matches 1.. run function unstable_sim:modes/match_stop
