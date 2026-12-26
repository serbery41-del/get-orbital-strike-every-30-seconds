# Runs every 10 ticks from the timer divider.
bossbar set unstable_sim:main players @a[tag=usim_in_match]
bossbar set unstable_sim:orbital players @a[tag=usim_in_match]
execute if score #usim_mode usim_mode matches 0 run bossbar set unstable_sim:main visible false
execute if score #usim_mode usim_mode matches 0 run bossbar set unstable_sim:orbital visible false
execute if score #usim_mode usim_mode matches 1 run bossbar set unstable_sim:main visible true
execute if score #usim_mode usim_mode matches 3.. run bossbar set unstable_sim:main visible true
execute if score #usim_mode usim_mode matches 2 run bossbar set unstable_sim:orbital visible true
execute if score #usim_mode usim_mode matches 1 run bossbar set unstable_sim:main name {"text":"Law Siege"}
execute if score #usim_mode usim_mode matches 2 run bossbar set unstable_sim:main name {"text":"Orbital Defense"}
execute if score #usim_mode usim_mode matches 3 run bossbar set unstable_sim:main name {"text":"Duel"}
execute if score #usim_mode usim_mode matches 4 run bossbar set unstable_sim:main name {"text":"Hunt"}
execute if score #usim_mode usim_mode matches 2 run bossbar set unstable_sim:orbital name {"text":"Core Integrity"}
execute if score #usim_mode usim_mode matches 1 run bossbar set unstable_sim:main max 4
execute if score #usim_mode usim_mode matches 3 run bossbar set unstable_sim:main max 6000
execute if score #usim_mode usim_mode matches 4 run bossbar set unstable_sim:main max 10800
execute if score #usim_mode usim_mode matches 1 store result bossbar unstable_sim:main value run scoreboard players get #wave_number usim_wave
execute if score #usim_mode usim_mode matches 3.. store result bossbar unstable_sim:main value run scoreboard players get #match_timer usim_timer
execute if score #usim_mode usim_mode matches 2 store result bossbar unstable_sim:orbital value run scoreboard players get #core_hp usim_core_hp
execute if score #usim_mode usim_mode matches 1 as @a[tag=usim_in_match] run title @s actionbar {"text":"Law Siege - clear the wave"}
execute if score #usim_mode usim_mode matches 2 as @a[tag=usim_in_match] run title @s actionbar {"text":"Orbital Defense - hold the core"}
execute if score #usim_mode usim_mode matches 3 as @a[tag=usim_in_match] run title @s actionbar {"text":"Duel - first to fall loses"}
execute if score #usim_mode usim_mode matches 4 as @a[tag=usim_in_match] run title @s actionbar {"text":"Hunt - watch for the reveal pulse"}
execute if score #usim_mode usim_mode matches 1 if score #spawn_queue usim_wave matches 0 if score #wave_number usim_wave matches ..3 unless entity @e[tag=usim_bot_enemy] as @a[tag=usim_in_match] run title @s actionbar {"text":"Wave clear - /trigger wave_next"}
