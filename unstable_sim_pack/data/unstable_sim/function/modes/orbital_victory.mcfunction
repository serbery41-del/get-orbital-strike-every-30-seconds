# Core integrity reached zero: breach cinematic, then hub.
execute as @a[tag=usim_in_match] at @s run playsound minecraft:entity.generic.explode master @s ~ ~ ~ 1 0.6
title @a[tag=usim_in_match] title {"text":"CORE BREACHED"}
title @a[tag=usim_in_match] subtitle {"text":"Orbital Defense lost"}
function unstable_sim:modes/match_stop
