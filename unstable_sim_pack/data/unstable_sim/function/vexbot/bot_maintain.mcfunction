# Bot upkeep, throttled to once every ten ticks by #maint_div. Bots that
# fall off an arena edge or wander too far are recalled to their gate
# instead of getting stranded somewhere strange, the assassin stays
# invisible with a faint particle trail, and orbital attackers standing
# on the core chew through its integrity.
scoreboard players add #maint_div usim_cfg 1
# Assassin: keep invisibility fresh and leave a trackable trail.
execute if score #maint_div usim_cfg matches 10.. as @e[tag=usim_assassin] run effect give @s minecraft:invisibility 30 0 true
execute if score #maint_div usim_cfg matches 10.. as @e[tag=usim_assassin] at @s run particle minecraft:soul_fire_flame ~ ~0.8 ~ 0.4 0.4 0.4 0.01 3 normal @a[distance=..32]
# Record each bot's height so fell-off-the-edge bots can be recalled.
execute if score #maint_div usim_cfg matches 10.. as @e[tag=usim_bot_enemy] store result score @s usim_timer run data get entity @s Pos[1]
execute if score #maint_div usim_cfg matches 10.. as @e[tag=usim_bot_ally] store result score @s usim_timer run data get entity @s Pos[1]
execute if score #maint_div usim_cfg matches 10.. as @e[tag=usim_assassin] store result score @s usim_timer run data get entity @s Pos[1]
# Fall recall: below arena floor level means off the island.
execute if score #maint_div usim_cfg matches 10.. as @e[tag=usim_law_bot] if score @s usim_timer matches ..58 run tp @s 185 61 -45
execute if score #maint_div usim_cfg matches 10.. as @e[tag=usim_orbital_bot] if score @s usim_timer matches ..58 run tp @s -115 61 -45
execute if score #maint_div usim_cfg matches 10.. as @e[tag=usim_bot_ally] if score @s usim_timer matches ..58 run tp @s 150 61 -20
execute if score #maint_div usim_cfg matches 10.. as @e[tag=usim_assassin] if score @s usim_timer matches ..58 run tp @s 0 61 185
# Stray recall: far outside the home arena means knocked out of the fight.
execute if score #maint_div usim_cfg matches 10.. positioned 150 62 0 as @e[tag=usim_law_bot,distance=111..] run tp @s 185 61 -45
execute if score #maint_div usim_cfg matches 10.. positioned -150 62 0 as @e[tag=usim_orbital_bot,distance=111..] run tp @s -115 61 -45
execute if score #maint_div usim_cfg matches 10.. positioned 150 62 0 as @e[tag=usim_bot_ally,distance=141..] run tp @s 150 61 -20
execute if score #maint_div usim_cfg matches 10.. positioned 0 62 150 as @e[tag=usim_assassin,distance=111..] run tp @s 0 61 185
# Orbital attackers on the core deal damage to it, at most once per cycle.
execute if score #maint_div usim_cfg matches 10.. if score #usim_mode usim_mode matches 2 positioned -150 63 0 if entity @e[tag=usim_orbital_bot,distance=..7] run function unstable_sim:modes/orbital_core_hit
execute if score #maint_div usim_cfg matches 10.. run scoreboard players set #maint_div usim_cfg 0
