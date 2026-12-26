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
# Hunt reveal pulse: every 10 seconds the assassin glows briefly so the
# invisibility stays fair. Players are the targets, never the glowing ones.
execute if score #usim_mode usim_mode matches 4 run scoreboard players remove #reveal_timer usim_timer 1
execute if score #usim_mode usim_mode matches 4 if score #reveal_timer usim_timer matches ..0 as @e[tag=usim_assassin] run effect give @s minecraft:glowing 10 0 true
execute if score #usim_mode usim_mode matches 4 if score #reveal_timer usim_timer matches ..0 as @a[tag=usim_in_match] at @s run playsound minecraft:entity.warden.heartbeat master @s ~ ~ ~ 1 1
execute if score #usim_mode usim_mode matches 4 if score #reveal_timer usim_timer matches ..0 run scoreboard players set #reveal_timer usim_timer 200
# Law Siege ends in victory once the final wave queue is empty and no enemy
# bots remain. The ally hero never blocks the win check.
execute if score #usim_mode usim_mode matches 1 if score #wave_number usim_wave matches 4.. if score #spawn_queue usim_wave matches 0 unless entity @e[tag=usim_bot_enemy] run function unstable_sim:modes/law_victory
# Orbital Defense is held once the attacker queue is empty and every
# attacker is down, with the core still above zero.
execute if score #usim_mode usim_mode matches 2 if score #spawn_queue usim_wave matches 0 unless entity @e[tag=usim_bot_enemy] run function unstable_sim:modes/orbital_defense_victory
# Hard timeout returns everyone to the hub.
execute if score #match_timer usim_timer matches ..0 if score #usim_mode usim_mode matches 1.. run function unstable_sim:modes/match_stop
