# ApexPvP Release v2

32 gamemodes (11 improved + 21 new), realistic rebalanced kits built from
**`KIts.zip`** (Drive), and every map **built from scratch with a border** —
including a flat-world Crystal arena and player custom kits. Start with `RELEASE_NOTES.md` for the
old→new breakdown per gamemode and the Spear/Mace kit redesign.

## Layout

```
apex-pvp/
  kits/               32 gamemode kits + hero-spear / hero-mace / hero-spear-mace
                      (slot JSON: same format as KIts.zip — 0-8 hotbar, 9-35 inv,
                       36-39 armor, 40 offhand)
  kits.yml            human-readable kit totals per gamemode
  custom_kits.yml + CUSTOM_KITS.md   player custom kits: config + guide
  custom-kits/examples/  4 ready-to-load customized example kits
  gamemodes.yml       mode -> kit, map, border, rules (egaps: none, totem caps...)
  maps.yml            per-map size, border, spawns, structure/function ids
  maps/
    MAPS.md           map table
    structures/       <map>.nbt templates  (/place template apex:<map> ~ ~ ~)
    functions/apex/   build_<map>.mcfunction + build_all.mcfunction
  datapack/           drop-in datapack (world/datapacks/ApexPvPMaps) with both
  tools/
    rebalance_kits.py KIts.zip -> realistic kits (egap=0, totem caps, pot targets)
    build_maps.py     generates all maps + datapack + yml configs
    validate_release.py  checks every rule above; must print PASS
    make_custom_kits.py  custom-kit examples -> slot JSONs + datapack loot loaders
  dist/               built release zip goes here (uploaded to Drive, git-ignored)
```

## Quick start

1. Copy `kits/*.json` to your kit system's kit folder.
2. Copy `datapack/` to `<world>/datapacks/ApexPvPMaps`, run `/reload`.
3. Stand on flat ground and run `/function apex:build_all`
   (builds all 31 bordered arenas in a row, 256 blocks apart),
   or build one map: `/function apex:build_crystal_arena`.
4. Apply `border_size` worldborder + `spawn_a`/`spawn_b` from `maps.yml`
   (spawn offsets are also in each build function's header comments).

## Regenerating

```bash
python3 apex-pvp/tools/rebalance_kits.py    # needs google_drive/KIts.zip
python3 apex-pvp/tools/build_maps.py
python3 apex-pvp/tools/make_custom_kits.py  # custom-kit examples + loot loaders
python3 apex-pvp/tools/validate_release.py  # expect: PASS
```

## Headline rules (all kits)

- **Enchanted golden apples: 0** in every gamemode kit
- **Totems:** Spear/Mace heroes = 2 total · **Crystal/Anchor = 15 (burst meta normal)** · Pot/UHC = 0 · vanilla duels = 0–1
- **Spear/Mace pots:** 8× Strong Strength + 8× Strong Speed (+2 Fire Res) — splash before the fight
- **Borders:** every map — bedrock base, wall ring (height 6–16 by mode),
  glowstone cap, corner pillars; Crystal arena is a flat world (one flat obsidian
  superflat layer inside height-10 obsidian border walls)
- **Maces:** every mace carries Wind Burst II (Density) or I (Breach)
- **Mole PvP:** sealed underground arena you tunnel through; wool/levers/pickaxe/axe kit, full inventory
- **Lobby:** buildable 41x41 pavilion (`apex:build_lobby`); plugin `/apexpvp lobby` builds/remembers it at spawn, `/apexpvp menu` picks a gamemode (kit + arena south of the lobby)
- **Custom kits:** players create/save/edit their own variants within caps —
  `CUSTOM_KITS.md`, `custom_kits.yml`, examples in `custom-kits/examples/`
- **Smooth inventories:** compacted + filled — **all 32 kits use all 41 slots**
  (no free slots, no holes), including Sword/Axe/Diamond SMP
- **Enchant polish:** every diamond/netherite sword & axe Sharpness V, armor Protection IV
  (+ Unbreaking III), boots Feather Falling IV, bows Power V, crossbows Quick Charge III,
  pickaxes Efficiency V; all potions are splash; pearls standardized to 32 (Pot/UHC keep 16)
  and food-filled (23–29 slots, pot-free identity preserved)
