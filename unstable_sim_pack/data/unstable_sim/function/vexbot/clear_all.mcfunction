# Remove every bot this pack spawned. Clearing is by the usim_bot tag
# only, never a blind entity sweep, so players and world mobs are safe.
# Profile values live on #vexbot_profile usim_cfg:
# 1 = vexbot command set, 2 = legacy vexbot command set, 3 = vanilla fallback.
# Profile 1 template (adapt to your VexBot build):
# execute if score #vexbot_profile usim_cfg matches 1 run vexbot clear tag usim_bot
# Profile 2 template (legacy command name):
# execute if score #vexbot_profile usim_cfg matches 2 run vexbotLegacy clear tag usim_bot
execute if score #vexbot_profile usim_cfg matches 3 run kill @e[tag=usim_bot]
execute if score #vexbot_profile usim_cfg matches 3 run kill @e[type=minecraft:marker,tag=usim_strike_marker]
