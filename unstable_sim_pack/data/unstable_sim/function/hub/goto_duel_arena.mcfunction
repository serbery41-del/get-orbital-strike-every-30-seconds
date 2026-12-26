scoreboard players set @s goto_duel 0
scoreboard players enable @s goto_duel
tag @s remove usim_lobby
tag @s add usim_in_match
tp @s 0 66 150
title @s title {"text":"Duel Arena"}
playsound minecraft:ui.button.click master @s ~ ~ ~ 1 1
