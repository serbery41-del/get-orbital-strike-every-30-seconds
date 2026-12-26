# Send the caller to the hub, clear match state, ready every trigger.
scoreboard players set @s lobby 0
scoreboard players enable @s lobby
scoreboard players set @s regear 0
scoreboard players enable @s regear
scoreboard players set @s nuke 0
scoreboard players enable @s nuke
scoreboard players set @s nuke_3 0
scoreboard players enable @s nuke_3
scoreboard players set @s stab 0
scoreboard players enable @s stab
scoreboard players set @s wither_cannon 0
scoreboard players enable @s wither_cannon
scoreboard players set @s wave_next 0
scoreboard players enable @s wave_next
scoreboard players set @s reset_arena 0
scoreboard players enable @s reset_arena
scoreboard players set @s goto_hub 0
scoreboard players enable @s goto_hub
scoreboard players set @s goto_law 0
scoreboard players enable @s goto_law
scoreboard players set @s goto_end 0
scoreboard players enable @s goto_end
scoreboard players set @s goto_orbital 0
scoreboard players enable @s goto_orbital
scoreboard players set @s goto_duel 0
scoreboard players enable @s goto_duel
tag @s remove usim_in_match
tag @s add usim_lobby
team leave @s
effect clear @s
gamemode adventure @s
scoreboard players set @s usim_cd_regear 0
scoreboard players set @s usim_cd_nuke 0
scoreboard players set @s usim_cd_stab 0
scoreboard players set @s usim_cd_wither 0
tp @s 0 62 0
playsound minecraft:ui.button.click master @s ~ ~ ~ 1 1.2
title @s actionbar {"text":"Unstable Sim Hub - use triggers to travel"}
