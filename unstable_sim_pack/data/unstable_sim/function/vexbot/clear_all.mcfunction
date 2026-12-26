# VexBot adapters. Profile values live on #vexbot_profile usim_cfg:
# 1 = default vexbot command set, 2 = legacy vexbot command set, 3 = vanilla fallback mobs.
# Swap the commented template lines below for your VexBot build syntax; the pack logic never changes.
# Profile 1 template (adapt to your VexBot build):
# execute if score #vexbot_profile usim_cfg matches 1 run vexbot clear tag usim_bot
# Profile 2 template (legacy command name):
# execute if score #vexbot_profile usim_cfg matches 2 run vexbotLegacy clear tag usim_bot
execute if score #vexbot_profile usim_cfg matches 3 run kill @e[type=minecraft:zombie,tag=usim_bot]
execute if score #vexbot_profile usim_cfg matches 3 run kill @e[type=minecraft:wither_skeleton,tag=usim_bot]
execute if score #vexbot_profile usim_cfg matches 3 run kill @e[type=minecraft:vindicator,tag=usim_bot]
execute if score #vexbot_profile usim_cfg matches 3 run kill @e[type=minecraft:marker,tag=usim_strike_marker]
