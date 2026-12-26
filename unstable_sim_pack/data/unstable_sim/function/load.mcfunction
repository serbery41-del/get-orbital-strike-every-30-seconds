# Unstable Sim Pack - load. Runs on world load and every datapack reload.
# Objectives: config/state, per-player cooldowns, telegraph markers, triggers.
scoreboard objectives add usim_cfg dummy {"text":"USIM Config"}
scoreboard objectives add usim_mode dummy {"text":"USIM Mode"}
scoreboard objectives add usim_wave dummy {"text":"USIM Wave"}
scoreboard objectives add usim_timer dummy {"text":"USIM Timer"}
scoreboard objectives add usim_core_hp dummy {"text":"USIM Core HP"}
scoreboard objectives add usim_kills dummy {"text":"USIM Kills"}
scoreboard objectives add usim_deaths dummy {"text":"USIM Deaths"}
scoreboard objectives add usim_cd_regear dummy {"text":"USIM Regear Cooldown"}
scoreboard objectives add usim_cd_nuke dummy {"text":"USIM Nuke Cooldown"}
scoreboard objectives add usim_cd_stab dummy {"text":"USIM Stab Cooldown"}
scoreboard objectives add usim_cd_wither dummy {"text":"USIM Wither Cooldown"}
scoreboard objectives add usim_fuse dummy {"text":"USIM Fuse"}
scoreboard objectives add usim_kind dummy {"text":"USIM Strike Kind"}
scoreboard objectives add lobby trigger {"text":"Lobby"}
scoreboard objectives add regear trigger {"text":"Regear"}
scoreboard objectives add nuke trigger {"text":"Nuke"}
scoreboard objectives add nuke_3 trigger {"text":"Nuke x3"}
scoreboard objectives add stab trigger {"text":"Stab"}
scoreboard objectives add wither_cannon trigger {"text":"Wither Cannon"}
scoreboard objectives add wave_next trigger {"text":"Wave Next"}
scoreboard objectives add reset_arena trigger {"text":"Reset Arena"}
scoreboard objectives add goto_hub trigger {"text":"Goto Hub"}
scoreboard objectives add goto_law trigger {"text":"Goto Law HQ"}
scoreboard objectives add goto_end trigger {"text":"Goto End Island"}
scoreboard objectives add goto_orbital trigger {"text":"Goto Orbital Core"}
scoreboard objectives add goto_duel trigger {"text":"Goto Duel Arena"}
# Teams: defenders aqua, attackers red, heroes gold, bots dark red. No friendly fire inside a team.
team add usim_defenders {"text":"Defenders"}
team add usim_attackers {"text":"Attackers"}
team add usim_heroes {"text":"Heroes"}
team add usim_bots {"text":"Bots"}
team modify usim_defenders color aqua
team modify usim_attackers color red
team modify usim_heroes color gold
team modify usim_bots color dark_red
team modify usim_defenders friendlyFire false
team modify usim_attackers friendlyFire false
team modify usim_heroes friendlyFire false
team modify usim_bots friendlyFire false
# Bossbars.
bossbar add unstable_sim:main {"text":"Unstable Sim"}
bossbar set unstable_sim:main max 100
bossbar set unstable_sim:main color gold
bossbar set unstable_sim:main visible false
bossbar add unstable_sim:orbital {"text":"Core Integrity"}
bossbar set unstable_sim:orbital max 100
bossbar set unstable_sim:orbital color red
bossbar set unstable_sim:orbital visible false
# World rules suited to a replayable simulator map.
gamerule keepInventory true
gamerule doDaylightCycle false
gamerule doWeatherCycle false
gamerule announceAdvancements false
# Defaults on fake players. Tuning lives here and in tick values only.
scoreboard players set #tick_div usim_cfg 0
scoreboard players set #regear_cd_ticks usim_cfg 200
scoreboard players set #nuke_cd_ticks usim_cfg 300
scoreboard players set #stab_cd_ticks usim_cfg 120
scoreboard players set #wither_cd_ticks usim_cfg 200
scoreboard players set #bots_per_tick usim_cfg 2
scoreboard players set #vexbot_profile usim_cfg 1
scoreboard players set #core_max_hp usim_cfg 100
scoreboard players set #usim_mode usim_mode 0
scoreboard players set #wave_number usim_wave 1
scoreboard players set #spawn_queue usim_wave 0
scoreboard players set #spawn_batch usim_wave 0
scoreboard players set #match_timer usim_timer 0
scoreboard players set #reveal_timer usim_timer 200
scoreboard players operation #core_hp usim_core_hp = #core_max_hp usim_cfg
time set day
