# Attacker queue drained and every raider down, core intact: defenders
# held Orbital Defense. Celebrate briefly, then back to the hub.
execute as @a[tag=usim_in_match] at @s run playsound minecraft:ui.toast.challenge_complete master @s ~ ~ ~ 1 1
title @a[tag=usim_in_match] title {"text":"CORE HELD"}
title @a[tag=usim_in_match] subtitle {"text":"Orbital Defense won"}
function unstable_sim:modes/match_stop
