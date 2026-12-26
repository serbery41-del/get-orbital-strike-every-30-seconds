# Fresh players (no hub or match tag yet) are sent to the hub once.
execute as @a[tag=!usim_lobby,tag=!usim_in_match] run function unstable_sim:hub/lobby
# Hub and travel triggers. Each handler resets and re-enables its own trigger.
execute as @a[scores={lobby=1..}] run function unstable_sim:hub/lobby
execute as @a[scores={goto_hub=1..}] run function unstable_sim:hub/goto_hub
execute as @a[scores={goto_law=1..}] run function unstable_sim:hub/goto_law_hq
execute as @a[scores={goto_end=1..}] run function unstable_sim:hub/goto_end_island
execute as @a[scores={goto_orbital=1..}] run function unstable_sim:hub/goto_orbital_core
execute as @a[scores={goto_duel=1..}] run function unstable_sim:hub/goto_duel_arena
# Kit, wave and reset triggers.
execute as @a[scores={regear=1..}] run function unstable_sim:hub/regear
execute as @a[scores={wave_next=1..}] run function unstable_sim:modes/law_wave_next
execute as @a[scores={reset_arena=1..}] run function unstable_sim:arena/reset_arena
# Orbital safety: hub players can never fire a strike (handlers re-check this too).
execute as @a[tag=usim_lobby,scores={nuke=1..}] run playsound minecraft:block.note_block.bass master @s ~ ~ ~ 1 0.7
execute as @a[tag=usim_lobby,scores={nuke=1..}] run title @s actionbar {"text":"Orbitals are locked in the hub"}
execute as @a[tag=usim_lobby,scores={nuke_3=1..}] run playsound minecraft:block.note_block.bass master @s ~ ~ ~ 1 0.7
execute as @a[tag=usim_lobby,scores={nuke_3=1..}] run title @s actionbar {"text":"Orbitals are locked in the hub"}
# Orbital triggers. Handlers gate on tag and cooldown, then reset the trigger.
execute as @a[scores={nuke=1..}] run function unstable_sim:orbitals/strike_nuke
execute as @a[scores={nuke_3=1..}] run function unstable_sim:orbitals/strike_nuke_3
execute as @a[scores={stab=1..}] run function unstable_sim:orbitals/strike_stab
execute as @a[scores={wither_cannon=1..}] run function unstable_sim:orbitals/strike_wither_cannon
