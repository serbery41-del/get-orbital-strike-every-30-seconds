scoreboard players set @s goto_orbital 0
scoreboard players enable @s goto_orbital
tag @s remove usim_lobby
tag @s add usim_in_match
tp @s -120 66 0
title @s title {"text":"Orbital Core"}
playsound minecraft:ui.button.click master @s ~ ~ ~ 1 1
