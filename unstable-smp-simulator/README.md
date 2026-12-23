# Unstable SMP — Wraith Island & Great Sea Simulator (Java 26.2)

An original full-scale recreation from the supplied landmark specification, **not the
original Unstable SMP world** and not an exact video reconstruction. No original map
files, proprietary builds, skins or textures were supplied or copied.

## Install the world ZIP

1. Back up any existing worlds.
2. Extract **only `Unstable_SMP_Simulator/`** into your launcher's `saves/` folder.
   Its `level.dat` must be directly inside that folder (not inside another nested ZIP).
3. Start **Minecraft Java 26.2**. The terrain works without mods. For bots, install the
   **Fabric 26.2** build of **VexBot** and its declared dependencies (including Fabric API)
   separately from the official publisher. No VexBot JAR is redistributed here.
4. Open the world. Spawn is in the glass observation citadel at `0 176 0`.
5. Press the labelled lobby buttons, or use the commands below (cheats enabled).

The `Toolkit/` directory is not a second world: it contains the generator, requirements,
full WorldEdit schematic and an exact generated-block map preview.

## Controls

- `/function unstable_sim:scenario/duel` — Wemmbu versus FlameFrags.
- `/function unstable_sim:scenario/waves` — allied heroes versus **40 Law bots at a time**,
  up to **25 waves / 1,000 total** as previous waves die. This is NOT 1,000 concurrent bots.
- `/function unstable_sim:scenario/chaos` — hero/Wraith/Law free-for-all teams.
- `/function unstable_sim:scenario/stop` — removes only simulator-named VexBots/teams.
- `/function unstable_sim:rebuild_all` — complete staged reset, all six sectors.
- `/trigger us_menu set 1` / `2` / `3` / `4` — same buttons, no OP needed after initialization.

Use spectator mode to watch, or take supplies from the lobby preview chests and join in.
Scenario equipment functions target simulator bots, not your own inventory. Reset saves
and restores players' game modes, moves them to the lobby and preserves player inventories.
Use only in this dedicated world: reset intentionally overwrites the whole map footprint.

## Actual physical map

A continuous **512×512** ready-built ocean world (playable specification area -250..250),
solid bedrock/stone/gravel seabed around Y=35, deep water to Y=62, and five terrain-connected
battle landmarks. The glass lobby is above the requested battle height, at Y=175.

- Jagged ~75-radius basalt/blackstone island, ruined gothic walls, accessible tower/spire
  to Y=112, courtyard at Y=74, blast shields, webs, crystal pedestals and a real crypt.
- Underground chamber Y=42..60: trapdoor/ladder access with a sticky-piston/lever cap,
  ritual altar, backup Totems, charges and pearls.
- Western glaciers, two half-sunken warships and up/down bubble columns.
- Damaged obsidian/crying-obsidian bridge at Y=86, pearl-clutch gaps, ascent stairways,
  pillar cover and ladder-accessible elevated mace drop platforms.
- Quartz/gold Law fortress, tents, four watchtowers, lit beacons, piers and **three galleons**.
- Scorched badlands and a circular **70-wide crater**, rim ~Y=69, floor Y=44,
  with magma/glass/concrete lining and vertical combat ruins.
- Glass-floor observation citadel, four equipped preview stands, stocked kit chests,
  clickable control signs and four physical scenario/reset buttons.

## Reset performance and safety

`build_sector_1` through `build_sector_6` chain all chunk jobs. Each reset batch changes
at most **8,192 block positions** and contains at most **64 commands including its
schedule**. Every batch is scheduled at least one tick apart; every fill is ≤4,096 blocks.
The reset restores air too (so new player blocks disappear), and explicitly restores
chest inventories, signs, webs and preview stands. One chunk ticket is held at a time.
It waits for chunks to load instead of hitting unloaded-block errors. The whole reset
is deliberately multi-minute at normal tick speed, not an instant 500×500 paste.

Do not restart midway through a reset. On interruption, run `rebuild_all` again in a
fresh server session after `/function unstable_sim:reset/finish` to clear the lock.
Do not pre-forceload these chunks yourself: reset removes its ticket after each chunk;
vanilla does not distinguish tickets added by other administrators at the same location.
`max_command_sequence_length` does not need to be increased. Command count bounds do
not guarantee a particular TPS on weak hardware or with destructive bot combat.

## VexBot integration: no invented API

The adapter uses the publisher's documented 3.x commands: `spawn`, `settings`, `team`,
`goto`, `kill` and ordinary Minecraft component-format item commands. The requested
`/vexbot kit` and `/vexbot ai` aliases are not present in that reference, so they are
**not fabricated**. Actor loadouts are applied directly to real VexBot fake players,
including offhand Totems, Density V/Wind Burst III mace, elytra, crystals/anchors,
Multishot crossbow with explosive rockets, and Riptide III + Speed II for the Wraith.

`/vexbot settings advancedspawn true` runs on load. Hero-specific settings are isolated
in teams. Wemmbu gets pearl-catch/elytra-mace/web settings and a recovery route ordered
when below Y=64. Law squads spawn on galleon decks in small scheduled increments, split
between bridge and ocean approaches and acquire hero targets. Combat decisions, exact
combos, pearl throws, elytra swaps and crystal/anchor placement remain **VexBot-engine
behavior**, not deterministic replays. This map does not implement or replace that AI.
Recovery route orders are not a guarantee that every falling bot will successfully pearl.

Without VexBot, Minecraft may report that VexBot adapter functions cannot load; geometry,
chests, lobby and native reset are separate. Install the correct mod to enable scenarios.
VexBot is ARR; install it separately and follow its publisher's terms. Publisher:
https://modrinth.com/plugin/vexbot
Command reference: https://mods.icondice.org/vexbot/wiki/commands
Settings reference: https://mods.icondice.org/vexbot/wiki/settings

## Regenerate / WorldEdit

Python 3.11+:

```sh
python -m pip install -r requirements.txt
python generate_unstable_map.py --output .
python validate_world.py --output .
```

Default outputs:

- `saves/Unstable_SMP_Simulator/` — complete ready-to-load Anvil world + embedded datapack.
- `unstable_sim_26_2/` — standalone modular datapack.
- `exports/Unstable_SMP_Full_Map.schem` — full **Sponge v3** schematic, DataVersion **4903**.
- `exports/Unstable_SMP_Simulator_26.2.zip` — installable world plus source toolkit.

`--overwrite` is explicit and destructive to this generator's named output world only.
Never point it at a played world without a backup. Schematic pastes require a WorldEdit
build supporting Java 26.2/DataVersion 4903; the versioned offset is included. For a
large paste use the server's asynchronous/queued WorldEdit implementation or the staged
datapack instead. Plain synchronous WorldEdit is not guaranteed lag-free. Armor-stand
previews are restored by the datapack rather than exported as schematic entities.

## Format/verification

Pinned Java 26.2: DataVersion **4903**, datapack **107.1**, protocol **776** (misode/mcmeta,
26.2-summary and 26.2-data). Modern component item stacks; no legacy `Count` or `tag`
item syntax. The generator uses `nbtlib` to write compressed region NBT, native 26.2 `level.dat`,
`data/minecraft/world_gen_settings.dat`, and dimension-local files under
`dimensions/minecraft/overworld/`.
Static validation checks all 1,024 chunks, palette packing, landmarks, inventories,
schematic volume, chain coverage and per-batch fill/command bounds. Real-server smoke
verification is provided separately; see `VERIFICATION.md` for actual results and limits.
