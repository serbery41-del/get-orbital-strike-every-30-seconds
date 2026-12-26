scoreboard players set @s goto_law 0
scoreboard players enable @s goto_law
tag @s remove usim_lobby
tag @s add usim_in_match
tp @s 150 66 0
title @s title {"text":"Law HQ"}
playsound minecraft:ui.button.click master @s ~ ~ ~ 1 1
