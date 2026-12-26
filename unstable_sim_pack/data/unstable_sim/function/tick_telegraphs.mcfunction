# Telegraphs first (warning rings, rising pings), then fuses burn down,
# then any marker that reaches zero detonates in the same tick.
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_fuse=60}] at @s run playsound minecraft:block.note_block.pling master @a[distance=..32] ~ ~ ~ 1 0.8
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_fuse=40}] at @s run playsound minecraft:block.note_block.pling master @a[distance=..32] ~ ~ ~ 1 1.1
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_fuse=20}] at @s run playsound minecraft:block.note_block.pling master @a[distance=..32] ~ ~ ~ 1 1.4
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_fuse=10}] at @s run playsound minecraft:block.note_block.pling master @a[distance=..32] ~ ~ ~ 1 1.8
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=1}] at @s run particle minecraft:dust 1 0.25 0.1 1.2 ~3 ~0.5 ~0 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=1}] at @s run particle minecraft:dust 1 0.25 0.1 1.2 ~2.12 ~0.5 ~2.12 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=1}] at @s run particle minecraft:dust 1 0.25 0.1 1.2 ~0 ~0.5 ~3 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=1}] at @s run particle minecraft:dust 1 0.25 0.1 1.2 ~-2.12 ~0.5 ~2.12 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=1}] at @s run particle minecraft:dust 1 0.25 0.1 1.2 ~-3 ~0.5 ~0 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=1}] at @s run particle minecraft:dust 1 0.25 0.1 1.2 ~-2.12 ~0.5 ~-2.12 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=1}] at @s run particle minecraft:dust 1 0.25 0.1 1.2 ~0 ~0.5 ~-3 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=1}] at @s run particle minecraft:dust 1 0.25 0.1 1.2 ~2.12 ~0.5 ~-2.12 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=1}] at @s run particle minecraft:flame ~ ~0.5 ~ 2 0.2 2 0.01 8 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=2}] at @s run particle minecraft:dust 1 0.6 0.1 1.2 ~3 ~0.5 ~0 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=2}] at @s run particle minecraft:dust 1 0.6 0.1 1.2 ~2.12 ~0.5 ~2.12 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=2}] at @s run particle minecraft:dust 1 0.6 0.1 1.2 ~0 ~0.5 ~3 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=2}] at @s run particle minecraft:dust 1 0.6 0.1 1.2 ~-2.12 ~0.5 ~2.12 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=2}] at @s run particle minecraft:dust 1 0.6 0.1 1.2 ~-3 ~0.5 ~0 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=2}] at @s run particle minecraft:dust 1 0.6 0.1 1.2 ~-2.12 ~0.5 ~-2.12 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=2}] at @s run particle minecraft:dust 1 0.6 0.1 1.2 ~0 ~0.5 ~-3 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=2}] at @s run particle minecraft:dust 1 0.6 0.1 1.2 ~2.12 ~0.5 ~-2.12 0 0 0 0.01 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=2}] at @s run particle minecraft:flame ~ ~0.5 ~ 2 0.2 2 0.01 8 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=3}] at @s run particle minecraft:end_rod ~ ~2 ~ 0.4 0.8 0.4 0 4 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=3}] at @s run particle minecraft:end_rod ~ ~6 ~ 0.4 0.8 0.4 0 4 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=3}] at @s run particle minecraft:end_rod ~ ~11 ~ 0.4 0.8 0.4 0 4 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=3}] at @s run particle minecraft:end_rod ~ ~17 ~ 0.4 0.8 0.4 0 4 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=3}] at @s run particle minecraft:end_rod ~ ~24 ~ 0.4 0.8 0.4 0 4 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=3}] at @s run particle minecraft:end_rod ~ ~32 ~ 0.4 0.8 0.4 0 4 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=3}] at @s run particle minecraft:sonic_boom ~ ~0.5 ~ 0 0 0 0 1 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=4}] at @s run particle minecraft:smoke ~ ~0.5 ~ 1 0.3 1 0.02 6 normal @a[distance=..48]
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_kind=4}] at @s run particle minecraft:soul_fire_flame ~ ~0.8 ~ 0.6 0.4 0.6 0.02 8 normal @a[distance=..48]
# Burn one tick of fuse on every live marker.
execute as @e[type=minecraft:marker,tag=usim_strike_marker] run scoreboard players remove @s usim_fuse 1
# Impact.
execute as @e[type=minecraft:marker,tag=usim_strike_marker,scores={usim_fuse=..0}] run function unstable_sim:orbitals/detonate_marker
