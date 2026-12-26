# Unstable Sim Pack

A datapack-only **Unstable SMP simulator map** for Minecraft Java
**1.21.11 - 26.2**: Law Siege waves, Orbital Defense, duels and an
invis-assassin Hunt, all driven by `/trigger` objectives, scoreboards,
marker telegraphs and clone rollback. Bots run on plain vanilla mobs by
default (profile 3) - no mods needed. VexBot owners can switch to the
adapter templates in `vexbot/` (profiles 1/2) instead.

## Install (30 seconds)

1. Copy `dist/unstable_sim_pack.zip` (built by the validator) into
   `saves/<your-world>/datapacks/`.
2. Open the world and run `/reload`. Optional (hardcore mode): in
   `server.properties` on a dedicated server nothing changes; datapacks load
   the same way. For a paper server, drop the zip in
   `<world>/datapacks/` and restart or `/reload`.
3. Run `/trigger lobby` once - you land in the hub with every trigger enabled.

Versions: the pack targets data pack formats 94 (1.21.11) through 107
(26.2) via `min_format`/`max_format`, uses the 1.21.11+ snake_case
gamerule names (`keep_inventory`, `advance_time`, ...), SNBT text and
`equipment:{}` mob gear, so it loads clean on both. Difficulty is forced
to Normal on load (peaceful would despawn every bot instantly), and a
`/reload` keeps your tuning and any match in progress.

## Full world map (download)

`maps/artifacts/unstable_sim_world.zip` is a complete Java world save
(1.21.11 format, DataVersion 4671 - newer versions offer a one-time
conversion on open). Delete any older copy of the world folder first,
then unzip into your `saves/` folder and open the `unstable_sim` world:

- hub platform at spawn (railed edge, bedrock safety floor under every
  platform) with the datapack already installed in
  `datapacks/unstable_sim_pack.zip`
- Law Simulator arena baked in at `100 54 -50`, Orbital Defense arena at
  `-200 54 -50`, duel platform at the duel box
- **reset backups pre-baked** at the clone boxes below, identical to the
  live arenas, so `/trigger reset_arena` works immediately with no
  snapshot step
- bot gate pads marked in terracotta/gold exactly where bots spawn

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

The downloaded world already has these baked in. Run the snapshot commands
once only after pasting schematics yourself, so `/trigger reset_arena` can
restore the arenas:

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
- `wave_next` - advance the Law Siege wave (adds to the queue, stops at wave 4)
- `reset_arena` - roll the active arena back to its backup box
- `nuke`, `nuke_3`, `stab`, `wither_cannon` - orbital strikes (match only,
  cooldown gated, locked while you are in the hub)

## Admin functions

- `unstable_sim:modes/law_start` - Law Siege, wave 1 (20 bots queued), hero ally
- `unstable_sim:modes/orbital_start` - Orbital Defense, 12 raiders queued,
  core at full integrity; raiders on the core drain it, empty queue + no
  raiders alive is a defenders' win
- `unstable_sim:modes/orbital_core_hit` - core loses 5 integrity; 0 is a breach
- `unstable_sim:modes/duel_start` - 1v1 duel in the duel arena
- `unstable_sim:modes/hunt_start` - Hunt with an invisible assassin
- `unstable_sim:modes/match_stop` - abort any mode and return everyone to the hub

Mode starts clear leftover bots first and hand out kits automatically:
defenders get `kit_defender`, duelists `kit_duel`, hunters `kit_unstable`,
plus the four Orbital Rods.

## Bots (how they behave now)

- **Vanilla by default.** `#vexbot_profile` defaults to 3, so the map runs
  with zero mods. Husks (wave 1) and wither skeletons (wave 2+, netherite)
  in full armor with swords and shields - husks and wither skeletons do
  not burn in the day-locked world, unlike plain zombies/skeletons.
- **Spread gates, never one block.** Each spawn type rotates through
  eight verified open-air gate pads (terracotta in the world), two spawns
  per tick at most, and the queue pauses while 14 enemies are already
  alive so waves trickle in instead of piling up.
- **Sane targeting.** The ally hero is an iron golem (it hunts undead and
  never swings at defenders; the old vindicator attacked players). Bots
  cannot pick up your drops, wear names only when targeted, and drop
  nothing. Bots that fall off an island edge or wander out of their arena
  are recalled to their gate by `vexbot/bot_maintain`.
- **Hunt assassin** is a fast invisible husk with a faint soul-particle
  trail, and the 10-second reveal pulse makes *it* glow briefly - players
  never glow.
- Wave 2+ mixes one diamond vanguard into every eight legion spawns, and
  Law victory lands when wave 4 is cleared (hero golem alive does not
  block it).

## VexBot profiles

Set `#vexbot_profile` on the `usim_cfg` objective:

```
/scoreboard players set #vexbot_profile usim_cfg 3
```

- `3` (default): vanilla fallback - husks, wither skeletons, an iron
  golem hero and the invisible husk assassin, so the whole map runs with
  no mods.
- `1`: use the commented template lines in
  `data/unstable_sim/function/vexbot/*.mcfunction` and swap in your VexBot
  build's spawn/clear syntax (keep the `usim_bot`, `usim_bot_enemy` /
  `usim_bot_ally` / `usim_assassin` and `usim_new_bot` tags) and uncomment
  them. Until then mode starts show an actionbar reminder, because the
  templates spawn nothing by themselves.
- `2`: legacy command-name variant of the same templates.

Bot spawns stay paced at two per tick either way.

## Tuning

All knobs are fake players on `usim_cfg`, set in `load.mcfunction`:
`#regear_cd_ticks` 200, `#nuke_cd_ticks` 300, `#stab_cd_ticks` 120,
`#wither_cd_ticks` 200, `#bots_per_tick` cycle cap 2, `#core_max_hp` 100,
`#max_bots_alive` 14, `#vexbot_profile` 3. Tuning survives `/reload`.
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
3. `/function unstable_sim:modes/law_start` - defenders in kit, hero golem
   posted, husks trickling in from the red gate pads two per tick.
4. `/trigger wave_next` a few times - waves add up to 30/45/60, stop at 4.
5. `/trigger nuke_3` then `/trigger stab` - telegraph rings, rising pings,
   staggered detonations.
6. `/trigger reset_arena` - arena restored from its (pre-baked) backup box.
7. `/function unstable_sim:modes/orbital_start` - raiders push both corners;
   leave the core alone and watch its integrity drain.
8. `/trigger lobby` - back to the hub, everything re-enabled.
