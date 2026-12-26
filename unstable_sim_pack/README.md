# Unstable Sim Pack

A datapack-only **Unstable SMP simulator map** for Minecraft Java **1.21.11**:
Law Siege waves, Orbital Defense, duels and an invis-assassin Hunt, all driven
by `/trigger` objectives, scoreboards, marker telegraphs and clone rollback.
Works with VexBot when you fill in the adapter templates, and with plain
vanilla mobs (profile 3) when you do not.

## Install (30 seconds)

1. Copy `dist/unstable_sim_pack.zip` (built by the validator) into
   `saves/<your-world>/datapacks/`.
2. Open the world and run `/reload`. Optional (hardcore mode): in
   `server.properties` on a dedicated server nothing changes; datapacks load
   the same way. For a paper server, drop the zip in
   `<world>/datapacks/` and restart or `/reload`.
3. Run `/trigger lobby` once - you land in the hub with every trigger enabled.

## Full world map (download)

`maps/artifacts/unstable_sim_world.zip` is a complete Java world save
(1.21.11, DataVersion 4671 - newer versions offer a one-time conversion on
open). Unzip it into your `saves/` folder and open the `unstable_sim` world:

- hub platform at spawn with the datapack already installed in
  `datapacks/unstable_sim_pack.zip` (no manual datapack step, backups already
  expected at the documented boxes - rollback clones copy the baked arenas)
- Law Simulator arena baked in at `100 54 -50`
- Orbital Defense arena baked in at `-200 54 -50`
- duel platform at the duel box

Rebuild it any time with `python3 tools/build_world.py` (uses the mcforge
canvases + the built datapack zip). The next section documents the same
arenas as paste-ready schematics if you would rather place them yourself.

## Maps (in `maps/`)

Ready-made arenas modeled on the reference simulator maps, sized to fit the
datapack boxes below. Paste them with WorldEdit (or Litematica), then run the
backup snapshots so rollback works:

| Map | Paste min corner | Fits box |
|-----|------------------|----------|
| `maps/artifacts/law_simulator` (.litematic/.schem) | `/tp @s 100 54 -50` then `//paste -o` | Law HQ `100 60 -50 .. 200 90 50` |
| `maps/artifacts/orbital_defense` (.litematic/.schem) | `/tp @s -200 54 -50` then `//paste -o` | Orbital `-200 60 -50 .. -100 90 50` |

- **Law Simulator** - Final Law Battle arena: End-island plaza, grey LAW
  fortress with four roofed towers, gold-sun banners and gatehouse, giant
  knight statue, banded kill-counter tower, sign-wall lobby on the south.
- **Orbital Defense** - Far Lands orbital array: three cannon towers with
  redstone beam columns, oxidized copper-bulb pillar forest, central core
  pylon on a quartz dais, machine shelves, south control room.

The duel arena box has no bundled map yet; build anything inside it and
snapshot the `-50 60 -400` backup the same way.

## Snapshot the backups

Run the snapshot commands once after pasting (or building) so
`/trigger reset_arena` can restore the arenas:

| Zone | Arena box | Backup box |
|------|-----------|------------|
| Law HQ | `100 60 -50` .. `200 90 50` | `-400 60 -50` .. `-300 90 50` |
| End Island / Orbital | `-200 60 -50` .. `-100 90 50` | `-700 60 -50` .. `-600 90 50` |
| Duel | `-50 60 100` .. `50 90 200` | `-50 60 -400` .. `50 90 -300` |

```
/clone 100 60 -50 200 90 50 -400 60 -50 replace
/clone -200 60 -50 -100 90 50 -700 60 -50 replace
/clone -50 60 100 50 90 200 -50 60 -400 replace
```

Move the boxes by editing the constants at the top of
`data/unstable_sim/function/arena/reset_*.mcfunction` and the travel points in
`data/unstable_sim/function/hub/goto_*.mcfunction` together.

## Player triggers

Enable them with `/trigger <name>` (the pack re-enables each one after use):

- `lobby`, `goto_hub`, `goto_law`, `goto_end`, `goto_orbital`, `goto_duel` - travel
- `regear` - restore the unstable kit (10 second cooldown)
- `wave_next` - advance the Law Siege wave
- `reset_arena` - roll the active arena back to its backup box
- `nuke`, `nuke_3`, `stab`, `wither_cannon` - orbital strikes (match only,
  cooldown gated, locked while you are in the hub)

## Admin functions

- `unstable_sim:modes/law_start` - Law Siege, wave 1 (20 bots queued)
- `unstable_sim:modes/orbital_start` - Orbital Defense, core at full integrity
- `unstable_sim:modes/orbital_core_hit` - core loses 5 integrity; 0 is a breach
- `unstable_sim:modes/duel_start` - 1v1 duel in the duel arena
- `unstable_sim:modes/hunt_start` - Hunt with an invisible assassin
- `unstable_sim:modes/match_stop` - abort any mode and return everyone to the hub

## VexBot profiles

Set `#vexbot_profile` on the `usim_cfg` objective:

```
/scoreboard players set #vexbot_profile usim_cfg 3
```

- `1` (default): use the commented template lines in
  `data/unstable_sim/function/vexbot/*.mcfunction` and swap in your VexBot
  build's spawn/clear syntax. Bot spawns stay paced at two per tick either way.
- `2`: legacy command-name variant of the same templates.
- `3`: vanilla fallback - tagged zombies, wither skeletons and a vindicator
  wearing the diamond/netherite kits, so the whole map runs with no mods.

## Tuning

All knobs are fake players on `usim_cfg`, set in `load.mcfunction`:
`#regear_cd_ticks` 200, `#nuke_cd_ticks` 300, `#stab_cd_ticks` 120,
`#wither_cd_ticks` 200, `#bots_per_tick` cycle cap 2, `#core_max_hp` 100.
Wave sizes (20/30/45/60) live in `modes/law_start` and `modes/law_wave_next`.

## Validate and package

```
python3 tools/validate_pack.py
```

Checks every JSON file, every function reference, every scoreboard objective
against `load.mcfunction`, and the no-stub rules, then writes
`dist/unstable_sim_pack.zip`. Exit code 0 means the pack is clean.

## 3-minute in-game test

1. `/trigger lobby` - hub, adventure mode, triggers enabled.
2. `/trigger regear` - unstable kit in inventory.
3. `/function unstable_sim:modes/law_start` then `/trigger wave_next` -
   paced bot spawns, two per tick.
4. `/trigger nuke_3` then `/trigger stab` - telegraph rings, rising pings,
   staggered detonations.
5. `/trigger reset_arena` - arena restored from its backup box.
6. `/trigger lobby` - back to the hub, everything re-enabled.
