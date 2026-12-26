# Runs with the marker as the caller. Branch by kind, apply impact, then remove the marker.
# Kind 1: nuke. Kind 2: nuke_3. Kind 3: stab. Kind 4: wither burst.
execute if score @s usim_kind matches 1 run summon minecraft:tnt ~ ~ ~ {Fuse:0}
execute if score @s usim_kind matches 1 run particle minecraft:explosion_emitter ~ ~1 ~ 0 0 0 0 1 normal @a[distance=..64]
execute if score @s usim_kind matches 1 run particle minecraft:lava ~ ~0.5 ~ 2 0.3 2 0.05 24 normal @a[distance=..64]
execute if score @s usim_kind matches 1 at @s as @a[distance=..8,tag=!usim_lobby] run damage @s 8
execute if score @s usim_kind matches 1 at @s as @a[distance=..6,tag=!usim_lobby] run effect give @s minecraft:levitation 1 2 true
execute if score @s usim_kind matches 1 run playsound minecraft:entity.generic.explode master @a[distance=..64] ~ ~ ~ 1 0.6
execute if score @s usim_kind matches 2 run summon minecraft:tnt ~ ~ ~ {Fuse:0}
execute if score @s usim_kind matches 2 run particle minecraft:explosion_emitter ~ ~1 ~ 0 0 0 0 1 normal @a[distance=..64]
execute if score @s usim_kind matches 2 run particle minecraft:flame ~ ~0.5 ~ 2 0.3 2 0.05 24 normal @a[distance=..64]
execute if score @s usim_kind matches 2 at @s as @a[distance=..6,tag=!usim_lobby] run damage @s 6
execute if score @s usim_kind matches 2 at @s as @a[distance=..5,tag=!usim_lobby] run effect give @s minecraft:levitation 1 1 true
execute if score @s usim_kind matches 2 run playsound minecraft:entity.generic.explode master @a[distance=..64] ~ ~ ~ 1 0.8
execute if score @s usim_kind matches 3 run particle minecraft:sonic_boom ~ ~1 ~ 0 0 0 0 1 normal @a[distance=..64]
execute if score @s usim_kind matches 3 run particle minecraft:end_rod ~ ~1 ~ 0.5 0.5 0.5 0.02 24 normal @a[distance=..64]
execute if score @s usim_kind matches 3 at @s as @a[distance=..3,tag=!usim_lobby] run damage @s 12
execute if score @s usim_kind matches 3 at @s as @a[distance=..3,tag=!usim_lobby] run effect give @s minecraft:slowness 3 4 true
execute if score @s usim_kind matches 3 at @s as @a[distance=..3,tag=!usim_lobby] run effect give @s minecraft:mining_fatigue 3 2 true
execute if score @s usim_kind matches 3 run playsound minecraft:entity.warden.sonic_boom master @a[distance=..64] ~ ~ ~ 1 1
execute if score @s usim_kind matches 4 run summon minecraft:wither_skull ~ ~1 ~ {}
execute if score @s usim_kind matches 4 run particle minecraft:explosion_emitter ~ ~1 ~ 0 0 0 0 1 normal @a[distance=..48]
execute if score @s usim_kind matches 4 run particle minecraft:soul_fire_flame ~ ~0.8 ~ 1 0.5 1 0.03 16 normal @a[distance=..48]
execute if score @s usim_kind matches 4 at @s as @a[distance=..4,tag=!usim_lobby] run damage @s 5
execute if score @s usim_kind matches 4 run playsound minecraft:entity.wither.shoot master @a[distance=..48] ~ ~ ~ 1 1.2
kill @s
