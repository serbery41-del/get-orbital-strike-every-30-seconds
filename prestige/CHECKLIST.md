# Prestige — 100-module implementation checklist (Minecraft 26.2)
**Build verified:** `./gradlew build moduleSmokeTest` green on CI (JDK 25, Minecraft 26.2) — see `.github/workflows/prestige-26.2.yml`.

Toolchain: Mojang (unobfuscated) names, `net.fabricmc.fabric-loom`, Java 25, Gradle 9.9.4 wrapper, Loom 1.20-SNAPSHOT, Fabric Loader 0.20.1, Fabric API 0.161.2+26.2.

Verification: `./gradlew build moduleSmokeTest` on CI (JDK 25) — the smoke test instantiates all 100 modules individually, round-trips every setting, toggles each module, calls tick/HUD hooks head-less, and exercises config + presets.


## Combat (30)

| # | Module | Implementation | Status |
|---:|---|---|---|
| 1 | Auto Mace | Swaps to a mace and strikes while falling onto a target below for smash damage. | [x] Implemented |
| 2 | Auto Totem | Keeps a totem of undying in the offhand once health drops below the threshold. | [x] Implemented |
| 3 | Auto Crystal | Crystal PvP cycle: places an end crystal on obsidian near the target and breaks it when predicted damage is favourable. | [x] Implemented |
| 4 | Auto Sword | Equips the best sword in the inventory while an enemy player is nearby. | [x] Implemented |
| 5 | Auto Axe | Equips the best axe — always in range, or only when the target is shield-blocking. | [x] Implemented |
| 6 | Auto Shield | Raises a shield in the offhand when an enemy player is looking at you and ready to strike. | [x] Implemented |
| 7 | Auto Armor | Combat-speed armour fitting: equips better armour pieces from the inventory, prioritised at low health. | [x] Implemented |
| 8 | Auto Potion | Drinks healing potions at low health and tops up Strength/Speed/Resistance buffs before they expire. | [x] Implemented |
| 9 | Auto Pearl | Throws an ender pearl to escape at low health or reposition onto a nearby enemy. | [x] Implemented |
| 10 | Auto Web | Places a cobweb at a nearby target's feet to slow them down (restores your previous hotbar slot afterwards). | [x] Implemented |
| 11 | Auto Trap | Encloses a nearby target's feet (and optionally head) in blocks. | [x] Implemented |
| 12 | Auto Anchor | Respawn-anchor trap cycle: places an anchor by the target, charges it with glowstone, then detonates it outside the Nether. | [x] Implemented |
| 13 | Auto Gap | Eats a golden apple (enchanted when preferred) at low health or when absorption is missing. | [x] Implemented |
| 14 | Auto Eat | Automatically eats the best food in your inventory when hunger (or saturation) runs low. | [x] Implemented |
| 15 | Auto Refill | Tops up hotbar stacks from matching items in the main inventory (one transfer per interval). | [x] Implemented |
| 16 | Auto Swap | Swaps in a fresh weapon when the held weapon's durability runs critically low (break-swap). | [x] Implemented |
| 17 | Auto Sprint | Holds sprint while you move (and while hunger allows). | [x] Implemented |
| 18 | Auto W-Tap | Briefly releases W/sprint each time you land a hit so sprint knockback resets, then re-engages. | [x] Implemented |
| 19 | Auto Crit | Times attacks for the falling crit window (and hops to open it when grounded). | [x] Implemented |
| 20 | Auto Shield Break | Swaps to the best axe and disables a blocking target's shield, then restores your previous weapon. | [x] Implemented |
| 21 | Trigger Bot | Attacks automatically when the crosshair is over a valid target and the swing is charged. | [x] Implemented |
| 22 | Aim Assist | Gently pulls your aim toward the nearest target inside your FOV while you attack. | [x] Implemented |
| 23 | Target HUD | Shows the current target's name, health bar and distance. | [x] Implemented |
| 24 | Kill Aura | Attacks the best target in range/FOV with rotation assist (multi-target optional). Authorized testing only. | [x] Implemented |
| 25 | Surround | Automatically places blast-resistant blocks around your feet (optional second layer). | [x] Implemented |
| 26 | Hole Snap | Snaps you into the nearest safe hole (solid floor and walls) within the search radius. | [x] Implemented |
| 27 | Totem Counter | Counts totem pops per player (totem leaves the offhand while they survive) with a HUD leaderboard. | [x] Implemented |
| 28 | Crystal Prediction | Predicts end-crystal damage to the nearest enemy and to yourself before you commit. | [x] Implemented |
| 29 | Mace Prediction | Estimates mace smash damage now and at the predicted landing fall distance onto the target below. | [x] Implemented |
| 30 | Projectile Prediction | Solves the intercept point and simulates the drop/drag arc for pearls, arrows, snowballs and fireballs. | [x] Implemented |

## Movement (10)

| # | Module | Implementation | Status |
|---:|---|---|---|
| 31 | Elytra Fly | Powered elytra flight: climb with Jump, descend with Sneak, glide forward with your view direction. | [x] Implemented |
| 32 | Speed | Scales horizontal velocity toward the configured speed while moving. | [x] Implemented |
| 33 | Flight | Creative-style flight from raw velocity shaping: Jump up, Sneak down, WASD horizontal. | [x] Implemented |
| 34 | Step | Instantly steps up single blocks without jumping (teleport or velocity boost). | [x] Implemented |
| 35 | Spider | Climbs vertically when pressed against a wall (auto web-climb). | [x] Implemented |
| 36 | Jesus | Walk (and stand) on liquids: buoyancy clamps sinking while you move across the surface. | [x] Implemented |
| 37 | No Fall | Prevents fall damage: spoofs the on-ground state in position packets near the ground, or clamps descent speed. | [x] Implemented |
| 38 | Freecam | Free camera exploration: detaches the camera (body frozen), WASD + Jump/Sneak to fly the camera; restores on disable. | [x] Implemented |
| 39 | Anti Knockback | Scales incoming knockback strength (via the knockback mixin); optional residual-velocity dampening after hits. | [x] Implemented |
| 40 | Velocity | Fine-grained velocity control: horizontal knockback scaling plus vertical scaling and jump/sprint resets on hit. | [x] Implemented |

## Visuals (10)

| # | Module | Implementation | Status |
|---:|---|---|---|
| 41 | ESP | Projected bounding-box ESP for players and mobs with health colouring. | [x] Implemented |
| 42 | Tracers | Lines from the screen edge point to every tracked entity (true 3D projection). | [x] Implemented |
| 43 | Nametags | Floating name/health/distance tags above entities (custom styling, works at any distance). | [x] Implemented |
| 44 | Storage ESP | Outlines nearby storage blocks (chests, shulkers, barrels, droppers...) through walls. | [x] Implemented |
| 45 | Chest Finder | Lists the nearest chests (incl. trapped/ender) by distance with directional markers. | [x] Implemented |
| 46 | X-Ray | Through-wall markers for ores and other valuable blocks in range (chunk scan). | [x] Implemented |
| 47 | Entity Indicators | Off-screen edge arrows point toward entities outside your view. | [x] Implemented |
| 48 | Player Highlights | Highlighted player boxes coloured by relation (friend/enemy/stranger) with held-item labels. | [x] Implemented |
| 49 | Trajectory Preview | Shows the full flight path and landing point of your next throw/shot from your current aim. | [x] Implemented |
| 50 | World Information | Ambient world readout: biome, day time, weather, dimension and position. | [x] Implemented |

## Inventory (10)

| # | Module | Implementation | Status |
|---:|---|---|---|
| 51 | Auto Inventory | Housekeeping: consolidates partial stacks and fills empty hotbar slots with useful gear. | [x] Implemented |
| 52 | Auto Loot | Shift-loots an open container slot by slot until it is empty. | [x] Implemented |
| 53 | Auto Tool | Auto-selects the best tool for the block under your crosshair (axe/shovel/pickaxe by block type). | [x] Implemented |
| 54 | Auto Mine | Walks to and continuously mines your chosen target block (crosshair or nearest ore/wood/stone). | [x] Implemented |
| 55 | Inventory Sorting | Sorts the main inventory (combat gear first, then tools, armour, consumables) one swap at a time. | [x] Implemented |
| 56 | Hotbar Manager | Maintains a fixed hotbar layout: each designated slot always holds its assigned item type. | [x] Implemented |
| 57 | Armor Manager | Swaps in the best spare armour when a worn piece's durability runs low (and fills empty slots). | [x] Implemented |
| 58 | Equipment Manager | Maintains your full loadout: offhand item, complete armour, and (optionally) best weapon in hand. | [x] Implemented |
| 59 | Item Search | Live inventory search: lists matching items with slot numbers and stack counts (edit Query in the GUI). | [x] Implemented |
| 60 | Durability Monitor | Durability bars/warnings for armour and held items; flags pieces about to break. | [x] Implemented |

## Utility (15)

| # | Module | Implementation | Status |
|---:|---|---|---|
| 61 | Auto Clicker | Repeatedly attacks/uses at a configurable CPS while the corresponding key is held. Testing use only. | [x] Implemented |
| 62 | Combat Logging | Writes a timestamped combat log (prestige/combat.log): damage taken/dealt, deaths and respawns. | [x] Implemented |
| 63 | Module Manager | Bulk module control panel: enable whole categories or disable everything, with a live status readout. | [x] Implemented |
| 64 | Friend System | Manage the friend list (persisted) used by combat modules to avoid targeting allies. Set a name, pick Add/Remove, flip Apply. | [x] Implemented |
| 65 | Enemy Tracker | Tracks marked enemies (manual list + players who damage you): last-seen position, distance and health. | [x] Implemented |
| 66 | Waypoints | Persistent world waypoints (also manageable via .waypoint chat commands) with through-wall markers. | [x] Implemented |
| 67 | Coordinates HUD | XYZ position with chunk coordinates and Nether-scaled (x/z / 8) conversion. | [x] Implemented |
| 68 | Direction HUD | Compass heading (8-wind + degrees) with a scrolling cardinal strip and pitch readout. | [x] Implemented |
| 69 | Potion HUD | Active status effects with amplifier levels and remaining-duration bars. | [x] Implemented |
| 70 | Armor HUD | Armour points readout with per-piece durability percentages. | [x] Implemented |
| 71 | FPS Display | Frame-rate readout with frame-time and a rolling FPS mini-graph. | [x] Implemented |
| 72 | CPS Display | Clicks-per-second counters for attacks and item uses (rolling 1s window). | [x] Implemented |
| 73 | Ping Display | Server latency readout with jitter and a rolling ping history graph. | [x] Implemented |
| 74 | Server Information | Connected server address, online player count, dimension and ping at a glance. | [x] Implemented |
| 75 | Session Statistics | Session counters: playtime, distance, blocks placed/broken, damage, kills/deaths and jumps. | [x] Implemented |

## World (10)

| # | Module | Implementation | Status |
|---:|---|---|---|
| 76 | Block Interaction | Shows targeted-block info and auto-uses interactable blocks (doors, buttons, chests...) while looking at them. | [x] Implemented |
| 77 | Scaffold | Bridges automatically: places blocks beneath (and ahead of) you while you walk over gaps. | [x] Implemented |
| 78 | Fast Place | Removes the item-use cooldown and (optionally) re-issues placement each tick while Use is held. | [x] Implemented |
| 79 | Fast Break | Accelerates block breaking by issuing extra vanilla break-progress updates per tick. | [x] Implemented |
| 80 | Reach Display | Live crosshair reach readout for blocks and entities, highlighted past your tolerance limit. | [x] Implemented |
| 81 | Mining Assistant | Estimates block-break progress for the block you're mining and suggests the best tool for it. | [x] Implemented |
| 82 | Ore Finder | Nearest-ores finder with a sorted distance list and through-wall markers (chunk scan). | [x] Implemented |
| 83 | Block Overlay | Enhanced outline for the block under your crosshair with hit-face highlighting and coordinates. | [x] Implemented |
| 84 | Schematic Viewer | Parses .litematic files from prestige/schematics/ and projects missing/matching blocks at your position. | [x] Implemented |
| 85 | Building Assistant | Procedural building helper: builds floors/walls/rings/pillars from your anchor point and facing. | [x] Implemented |

## Advanced (15)

| # | Module | Implementation | Status |
|---:|---|---|---|
| 86 | Packet Diagnostics | Per-type outbound packet counts/rates (fed by the Connection mixin) with top-talkers list. | [x] Implemented |
| 87 | Network Monitor | Connection health at a glance: packet rate, ping-derived quality rating and totals. | [x] Implemented |
| 88 | Latency Monitor | Latency history graph with min/average/max/jitter statistics from live ping samples. | [x] Implemented |
| 89 | Performance Monitor | Client performance readout: tick duration, FPS and rendered entity count with slow-tick warnings. | [x] Implemented |
| 90 | Memory Monitor | JVM heap usage (used/total/max) with live bars and an optional manual GC trigger. | [x] Implemented |
| 91 | Configuration Manager | Save/load/reset the full Prestige configuration (module states, keybinds, settings, friends, waypoints). | [x] Implemented |
| 92 | Profile Manager | Five named configuration profiles (prestige/profile-N.json) saved/loaded independently from the main config. | [x] Implemented |
| 93 | Theme Manager | Controls the Prestige accent colour and panel translucency used across the HUD and ClickGUI. | [x] Implemented |
| 94 | Notification Manager | Toast notifications for module toggles, warnings and events (duration/cap configurable). | [x] Implemented |
| 95 | Keybind Manager | Live list of every module keybind with duplicate-conflict highlighting (rebind in the ClickGUI). | [x] Implemented |
| 96 | Command Manager | Prestige chat commands (.toggle/.bind/.friend/.waypoint/.preset/.config...) handled locally, never sent to the server. | [x] Implemented |
| 97 | Event Logger | Rolling event log (toggles, damage, pops, packets) shown in the HUD and flushed to prestige/events.log. | [x] Implemented |
| 98 | Crash Diagnostics | Captures module/core exceptions into prestige/crash-diagnostics.txt with a live last-crash readout. | [x] Implemented |
| 99 | Module Search | Instant search across all 100 modules by name/description/category (edit Query here or with .search). | [x] Implemented |
| 100 | Feature Presets | One-click curated module sets: PvP, Legit, Builder, Miner, Survival — or everything off. | [x] Implemented |
