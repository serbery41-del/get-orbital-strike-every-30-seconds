# ApexPvP v2 lobby (pavilion). Run standing at the origin corner;
# the plugin (/apexpvp lobby) does this for you and remembers the spot.
# Spawn pad offset from origin: ~20 ~2 ~24 (south of the centre beacon).
fill ~ ~ ~ ~40 ~ ~40 bedrock
fill ~1 ~1 ~1 ~39 ~1 ~39 stone_bricks
fill ~ ~1 ~ ~40 ~1 ~ deepslate_bricks
fill ~ ~1 ~40 ~40 ~1 ~40 deepslate_bricks
fill ~ ~1 ~1 ~ ~1 ~39 deepslate_bricks
fill ~40 ~1 ~1 ~40 ~1 ~39 deepslate_bricks
setblock ~ ~1 ~ glowstone
setblock ~40 ~1 ~ glowstone
setblock ~ ~1 ~40 glowstone
setblock ~40 ~1 ~40 glowstone
fill ~18 ~1 ~18 ~22 ~1 ~22 polished_deepslate
setblock ~20 ~1 ~20 glowstone
fill ~19 ~2 ~19 ~21 ~5 ~21 deepslate_bricks
setblock ~20 ~6 ~20 glowstone
fill ~ ~2 ~ ~17 ~3 ~ deepslate_bricks
fill ~23 ~2 ~ ~40 ~3 ~ deepslate_bricks
fill ~ ~2 ~40 ~17 ~3 ~40 deepslate_bricks
fill ~23 ~2 ~40 ~40 ~3 ~40 deepslate_bricks
fill ~ ~2 ~1 ~ ~3 ~17 deepslate_bricks
fill ~ ~2 ~23 ~ ~3 ~39 deepslate_bricks
fill ~40 ~2 ~1 ~40 ~3 ~17 deepslate_bricks
fill ~40 ~2 ~23 ~40 ~3 ~39 deepslate_bricks
fill ~ ~2 ~ ~1 ~8 ~1 deepslate_bricks
fill ~39 ~2 ~ ~40 ~8 ~1 deepslate_bricks
fill ~ ~2 ~39 ~1 ~8 ~40 deepslate_bricks
fill ~39 ~2 ~39 ~40 ~8 ~40 deepslate_bricks
fill ~ ~9 ~ ~1 ~9 ~1 glowstone
fill ~39 ~9 ~ ~40 ~9 ~1 glowstone
fill ~ ~9 ~39 ~1 ~9 ~40 glowstone
fill ~39 ~9 ~39 ~40 ~9 ~40 glowstone
setblock ~20 ~2 ~1 oak_sign[rotation=8]{front_text:{messages:['{"text":"ApexPvP v2","bold":true,"color":"gold"}','{"text":"32 gamemodes"}','{"text":"/apexpvp menu"}','{"text":""}']}}
setblock ~20 ~2 ~39 oak_sign[rotation=0]{front_text:{messages:['{"text":"ApexPvP v2","bold":true,"color":"gold"}','{"text":"32 gamemodes"}','{"text":"/apexpvp menu"}','{"text":""}']}}
tellraw @s {"text":"[ApexPvP] lobby built (41x41 pavilion). Spawn pad ~20 ~2 ~24 from origin.","color":"gold"}
