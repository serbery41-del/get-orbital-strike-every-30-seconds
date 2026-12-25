# ApexPvP v2 maps (all built from scratch by tools/build_maps.py)

Every map: bedrock base -> border wall ring -> glowstone cap ring -> corner pillars.
Crystal arena is a flat world: one flat obsidian layer inside the border, nothing built on it.
Mole arena is underground: sealed ceiling, lanterns, diggable centre wall, ore speckles.
Open maps also carry seeded terrain scatter (stepped mounds, ruin walls), plaza arenas a stepped centre podium.

| Map | Gamemode | Size | Border height | Wall | Floor | Centre feature |
|---|---|---|---|---|---|---|
| `spear_mace_arena` | Spear Mace | 64x64 | 8 | deepslate_bricks | deepslate_tiles | wind_pillars |
| `mace_arena` | Mace | 64x64 | 8 | deepslate_bricks | deepslate_tiles | wind_pillars |
| `sword_arena` | Sword | 48x48 | 6 | deepslate_bricks | stone_bricks | plaza |
| `axe_arena` | Axe | 48x48 | 6 | deepslate_bricks | mossy_stone_bricks | plaza |
| `pot_arena` | Pot | 48x48 | 7 | deepslate_bricks | stone_bricks | pot_cross |
| `uhc_arena` | UHC | 72x72 | 8 | deepslate_bricks | grass_block | mixed |
| `smp_arena` | SMP | 96x96 | 8 | deepslate_bricks | grass_block | pillars |
| `diasmp_arena` | Diamond SMP | 80x80 | 8 | deepslate_bricks | grass_block | towers |
| `moneysmp_arena` | Money SMP | 80x80 | 8 | deepslate_bricks | smooth_stone | town |
| `nethop_arena` | Netherite OP | 64x64 | 9 | nether_bricks | nether_bricks | plaza |
| `cart_arena` | Cart (TNT Minecart) | 80x80 | 8 | deepslate_bricks | stone_bricks | cart_cross |
| `crystal_arena` | Crystal | 64x64 | 10 | obsidian | obsidian | flat |
| `anchor_arena` | Anchor | 64x64 | 9 | nether_bricks | netherrack | nether |
| `bow_arena` | Bow | 96x32 | 7 | deepslate_bricks | sandstone | end_platforms |
| `crossbow_arena` | Crossbow | 96x32 | 7 | deepslate_bricks | deepslate_tiles | end_platforms |
| `shield_arena` | Shield | 48x48 | 7 | cobblestone | cobblestone | cover |
| `spear_arena` | Spear Only | 64x64 | 8 | deepslate_bricks | deepslate_tiles | wind_pillars |
| `mace_only_arena` | Mace Only | 64x64 | 8 | deepslate_bricks | deepslate_tiles | wind_tall |
| `elytra_arena` | Elytra Mace | 96x96 | 16 | deepslate_bricks | polished_deepslate | platforms |
| `ocean_arena` | Trident Ocean | 64x64 | 8 | prismarine_bricks | prismarine_bricks | water |
| `law_hq_arena` | LAW HQ | 80x80 | 9 | deepslate_bricks | stone_bricks | fortress |
| `law_raid_arena` | LAW Raid | 80x80 | 8 | iron_bars | cobblestone | cells |
| `null_army_arena` | Null Army | 80x80 | 9 | obsidian | deepslate_tiles | fortress |
| `commander_arena` | Commander | 64x64 | 9 | obsidian | nether_bricks | boss |
| `parrot_army_arena` | Parrot Army | 72x72 | 8 | oak_log | grass_block | fortress |
| `wemmbu_arena` | Wemmbu | 64x64 | 9 | obsidian | end_stone | wind_pillars |
| `flame_arena` | Flame Mace | 64x64 | 9 | nether_bricks | netherrack | wind_pillars |
| `mafia_arena` | Mafia | 80x80 | 8 | bricks | terracotta | town |
| `prison_arena` | Prison Break | 72x72 | 8 | iron_bars | stone_bricks | cells |
| `lifesteal_arena` | Lifesteal | 64x64 | 8 | oak_log | grass_block | plaza |
| `forest_arena` | Forest Fight | 80x80 | 8 | oak_log | grass_block | forest |
| `mole_arena` | Mole PvP | 64x64 | 12 | deepslate_bricks | deepslate | underground |

Build any map with `/function apex:build_<map>` (datapack) or place its
structure template: `/place template apex:<map> ~ ~ ~`.
`apex:build_all` builds all maps in a row, 256 blocks apart.
Spawn offsets, worldborder sizes: see `../maps.yml`.
