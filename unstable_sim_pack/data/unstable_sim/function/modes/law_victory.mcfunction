# Final wave cleared: celebrate briefly, then send everyone back to the hub.
execute as @a[tag=usim_in_match] at @s run playsound minecraft:ui.toast.challenge_complete master @s ~ ~ ~ 1 1
title @a[tag=usim_in_match] title {"text":"LAW VICTORY"}
title @a[tag=usim_in_match] subtitle {"text":"The siege is broken"}
function unstable_sim:modes/match_stop
