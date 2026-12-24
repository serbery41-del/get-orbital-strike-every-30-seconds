# Prestige + BOB CLIENT — module checklist

Total: **149 modules** (100 original + 49 BOB testing suite).
**Build verified:** `./gradlew build moduleSmokeTest` green on CI (JDK 25, Minecraft 26.2) — see `.github/workflows/prestige-26.2.yml`.

## Combat Testing (10)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Attack Timing Analyzer | Measures swing intervals and cadence stability. | Implemented |
| 2 | Critical Hit Validation | Checks whether attacks satisfy vanilla critical-hit conditions. | Implemented |
| 3 | Mace Interaction Tester | Detects mace smash attacks and measures fall-density conditions. | Implemented |
| 4 | Shield Interaction Tester | Tracks shield raises, hits taken while blocking, and breaks. | Implemented |
| 5 | Knockback Consistency Tester | Samples knockback velocity on damage and measures variance. | Implemented |
| 6 | Combat Cooldown Analyzer | Samples attack-strength recharge while in combat. | Implemented |
| 7 | Entity Interaction Logger | Logs crosshair target changes with type and distance. | Implemented |
| 8 | Target Synchronization Tester | Compares crosshair target with the nearest entity. | Implemented |
| 9 | Hit Registration Analyzer | Verifies swings against a targeted entity actually register. | Implemented |
| 10 | Combat Desynchronization Detector | Flags ping spikes and velocity snaps during combat. | Implemented |

## Movement Testing (10)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Movement Prediction Analyzer | Flags unexplained single-tick velocity changes. | Implemented |
| 2 | Sprint State Validator | Cross-checks sprint state against movement input. | Implemented |
| 3 | Jump Physics Tester | Measures jump apex height and air time for consistency. | Implemented |
| 4 | Velocity Consistency Analyzer | Measures sprint speed variance on the ground. | Implemented |
| 5 | Elytra Physics Tester | Samples fall-flying speed and pitch/velocity correlation. | Implemented |
| 6 | Step Validation Tester | Detects one-tick step-ups and validates their heights. | Implemented |
| 7 | Collision Detection Analyzer | Tracks horizontal collisions and their durations. | Implemented |
| 8 | Ground State Validator | Cross-checks onGround against the block below the player. | Implemented |
| 9 | Fall Distance Analyzer | Tracks fall distance accumulation and landing events. | Implemented |
| 10 | Movement Desynchronization Detector | Watches for position snaps and server teleport corrections. | Implemented |

## Packet Diagnostics (10)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Packet Sequence Logger | Shows the most recent packet sequence with sequence numbers. | Implemented |
| 2 | Packet Timing Analyzer | Measures inter-arrival timing of movement packets. | Implemented |
| 3 | Packet Frequency Monitor | Ranks packet types by volume and shows overall rate. | Implemented |
| 4 | Packet Order Validator | Flags sequence anomalies: late keepalives and pong mismatches. | Implemented |
| 5 | Keepalive Monitor | Tracks server keepalive cadence and gaps. | Implemented |
| 6 | Transaction Synchronization Tester | Measures ping/pong round-trip health and ID matching. | Implemented |
| 7 | Position Update Logger | Samples outgoing position updates and rate. | Implemented |
| 8 | Rotation Update Logger | Tracks outgoing rotation updates and angular change rate. | Implemented |
| 9 | Packet Loss Simulator | TEST HARNESS: drops a % of your own outbound movement packets (authorized servers only). | Implemented |
| 10 | Network Latency Simulator | TEST HARNESS: delays your own outbound movement packets by a configured amount (authorized servers only). | Implemented |

## Inventory Testing (8)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Inventory Synchronization Tester | Diffs inventory snapshots; flags changes with no screen open. | Implemented |
| 2 | Slot Validation Analyzer | Validates stack counts stay within sane bounds. | Implemented |
| 3 | Item Swap Consistency Tester | Tracks hotbar selection and main-hand item swaps. | Implemented |
| 4 | Offhand Synchronization Tester | Tracks offhand item changes and empty transitions. | Implemented |
| 5 | Armor Update Analyzer | Detects armor equip/unequip changes per slot. | Implemented |
| 6 | Container Interaction Logger | Logs container menu opens and their types. | Implemented |
| 7 | Item Use Timing Tester | Times item-use sessions (eating, drinking, blocking). | Implemented |
| 8 | Inventory Desynchronization Detector | Flags sudden bursts of external inventory changes. | Implemented |

## Grim Analysis (11)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Detection Event Logger | Timeline of client-observable detection proxy events. | Implemented |
| 2 | False Positive Tracker | Counts warnings fired during expected-clean scenarios. | Implemented |
| 3 | Violation Level Monitor | Client-estimated proxy violation gauge (not server VL). | Implemented |
| 4 | Detection Timeline | Visual timeline of detection-proxy events over time. | Implemented |
| 5 | Test Scenario Manager | Defines run settings for the automated scenario framework. | Implemented |
| 6 | Evidence Recorder | Captures JSON evidence bundles (events, packets, metrics). | Implemented |
| 7 | Session Replay | Replays the recorded session event timeline. | Implemented |
| 8 | Detection Comparison | Compares this session against the newest evidence bundle. | Implemented |
| 9 | Test Result Exporter | Exports scenario reports to config/prestige/reports. | Implemented |
| 10 | Server Compatibility Analyzer | Scores connection stability signals for Grim testing. | Implemented |
| 11 | Test Dashboard | GRIM TEST DASHBOARD: active test, VL proxy, packets, latency, history. | Implemented |

## Combat (30)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Auto Mace | Swaps to a mace and strikes while falling onto a target below for smash damage. | Implemented |
| 2 | Auto Totem | Keeps a totem of undying in the offhand once health drops below the threshold. | Implemented |
| 3 | Auto Crystal | Crystal PvP cycle: places an end crystal on obsidian near the target and breaks it when predicted damage is favourable. | Implemented |
| 4 | Auto Sword | Equips the best sword in the inventory while an enemy player is nearby. | Implemented |
| 5 | Auto Axe | Equips the best axe — always in range, or only when the target is shield-blocking. | Implemented |
| 6 | Auto Shield | Raises a shield in the offhand when an enemy player is looking at you and ready to strike. | Implemented |
| 7 | Auto Armor | Combat-speed armour fitting: equips better armour pieces from the inventory, prioritised at low health. | Implemented |
| 8 | Auto Potion | Drinks healing potions at low health and tops up Strength/Speed/Resistance buffs before they expire. | Implemented |
| 9 | Auto Pearl | Throws an ender pearl to escape at low health or reposition onto a nearby enemy. | Implemented |
| 10 | Auto Web | Places a cobweb at a nearby target's feet to slow them down (restores your previous hotbar slot afterwards). | Implemented |
| 11 | Auto Trap | Encloses a nearby target's feet (and optionally head) in blocks. | Implemented |
| 12 | Auto Anchor | Respawn-anchor trap cycle: places an anchor by the target, charges it with glowstone, then detonates it outside the Nether. | Implemented |
| 13 | Auto Gap | Eats a golden apple (enchanted when preferred) at low health or when absorption is missing. | Implemented |
| 14 | Auto Eat | Automatically eats the best food in your inventory when hunger (or saturation) runs low. | Implemented |
| 15 | Auto Refill | Tops up hotbar stacks from matching items in the main inventory (one transfer per interval). | Implemented |
| 16 | Auto Swap | Swaps in a fresh weapon when the held weapon's durability runs critically low (break-swap). | Implemented |
| 17 | Auto Sprint | Holds sprint while you move (and while hunger allows). | Implemented |
| 18 | Auto W-Tap | Briefly releases W/sprint each time you land a hit so sprint knockback resets, then re-engages. | Implemented |
| 19 | Auto Crit | Times attacks for the falling crit window (and hops to open it when grounded). | Implemented |
| 20 | Auto Shield Break | Swaps to the best axe and disables a blocking target's shield, then restores your previous weapon. | Implemented |
| 21 | Trigger Bot | Attacks automatically when the crosshair is over a valid target and the swing is charged. | Implemented |
| 22 | Aim Assist | Gently pulls your aim toward the nearest target inside your FOV while you attack. | Implemented |
| 23 | Target HUD | Shows the current target's name, health bar and distance. | Implemented |
| 24 | Kill Aura | Attacks the best target in range/FOV with rotation assist (multi-target optional). Authorized testing only. | Implemented |
| 25 | Surround | Automatically places blast-resistant blocks around your feet (optional second layer). | Implemented |
| 26 | Hole Snap | Snaps you into the nearest safe hole (solid floor and walls) within the search radius. | Implemented |
| 27 | Totem Counter | Counts totem pops per player (totem leaves the offhand while they survive) with a HUD leaderboard. | Implemented |
| 28 | Crystal Prediction | Predicts end-crystal damage to the nearest enemy and to yourself before you commit. | Implemented |
| 29 | Mace Prediction | Estimates mace smash damage now and at the predicted landing fall distance onto the target below. | Implemented |
| 30 | Projectile Prediction | Solves the intercept point and simulates the drop/drag arc for pearls, arrows, snowballs and fireballs. | Implemented |

## Movement (10)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Elytra Fly | Powered elytra flight: climb with Jump, descend with Sneak, glide forward with your view direction. | Implemented |
| 2 | Speed | Scales horizontal velocity toward the configured speed while moving. | Implemented |
| 3 | Flight | Creative-style flight from raw velocity shaping: Jump up, Sneak down, WASD horizontal. | Implemented |
| 4 | Step | Instantly steps up single blocks without jumping (teleport or velocity boost). | Implemented |
| 5 | Spider | Climbs vertically when pressed against a wall (auto web-climb). | Implemented |
| 6 | Jesus | Walk (and stand) on liquids: buoyancy clamps sinking while you move across the surface. | Implemented |
| 7 | No Fall | Prevents fall damage: spoofs the on-ground state in position packets near the ground, or clamps descent speed. | Implemented |
| 8 | Freecam | Free camera exploration: detaches the camera (body frozen), WASD + Jump/Sneak to fly the camera; restores on disable. | Implemented |
| 9 | Anti Knockback | Scales incoming knockback strength (via the knockback mixin); optional residual-velocity dampening after hits. | Implemented |
| 10 | Velocity | Fine-grained velocity control: horizontal knockback scaling plus vertical scaling and jump/sprint resets on hit. | Implemented |

## Visuals (10)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | ESP | Projected bounding-box ESP for players and mobs with health colouring. | Implemented |
| 2 | Tracers | Lines from the screen edge point to every tracked entity (true 3D projection). | Implemented |
| 3 | Nametags | Floating name/health/distance tags above entities (custom styling, works at any distance). | Implemented |
| 4 | Storage ESP | Outlines nearby storage blocks (chests, shulkers, barrels, droppers...) through walls. | Implemented |
| 5 | Chest Finder | Lists the nearest chests (incl. trapped/ender) by distance with directional markers. | Implemented |
| 6 | X-Ray | Through-wall markers for ores and other valuable blocks in range (chunk scan). | Implemented |
| 7 | Entity Indicators | Off-screen edge arrows point toward entities outside your view. | Implemented |
| 8 | Player Highlights | Highlighted player boxes coloured by relation (friend/enemy/stranger) with held-item labels. | Implemented |
| 9 | Trajectory Preview | Shows the full flight path and landing point of your next throw/shot from your current aim. | Implemented |
| 10 | World Information | Ambient world readout: biome, day time, weather, dimension and position. | Implemented |

## Inventory (10)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Auto Inventory | Housekeeping: consolidates partial stacks and fills empty hotbar slots with useful gear. | Implemented |
| 2 | Auto Loot | Shift-loots an open container slot by slot until it is empty. | Implemented |
| 3 | Auto Tool | Auto-selects the best tool for the block under your crosshair (axe/shovel/pickaxe by block type). | Implemented |
| 4 | Auto Mine | Walks to and continuously mines your chosen target block (crosshair or nearest ore/wood/stone). | Implemented |
| 5 | Inventory Sorting | Sorts the main inventory (combat gear first, then tools, armour, consumables) one swap at a time. | Implemented |
| 6 | Hotbar Manager | Maintains a fixed hotbar layout: each designated slot always holds its assigned item type. | Implemented |
| 7 | Armor Manager | Swaps in the best spare armour when a worn piece's durability runs low (and fills empty slots). | Implemented |
| 8 | Equipment Manager | Maintains your full loadout: offhand item, complete armour, and (optionally) best weapon in hand. | Implemented |
| 9 | Item Search | Live inventory search: lists matching items with slot numbers and stack counts (edit Query in the GUI). | Implemented |
| 10 | Durability Monitor | Durability bars/warnings for armour and held items; flags pieces about to break. | Implemented |

## Utility (15)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Auto Clicker | Repeatedly attacks/uses at a configurable CPS while the corresponding key is held. Testing use only. | Implemented |
| 2 | Combat Logging | Writes a timestamped combat log (prestige/combat.log): damage taken/dealt, deaths and respawns. | Implemented |
| 3 | Module Manager | Bulk module control panel: enable whole categories or disable everything, with a live status readout. | Implemented |
| 4 | Friend System | Manage the friend list (persisted) used by combat modules to avoid targeting allies. Set a name, pick Add/Remove, flip Apply. | Implemented |
| 5 | Enemy Tracker | Tracks marked enemies (manual list + players who damage you): last-seen position, distance and health. | Implemented |
| 6 | Waypoints | Persistent world waypoints (also manageable via .waypoint chat commands) with through-wall markers. | Implemented |
| 7 | Coordinates HUD | XYZ position with chunk coordinates and Nether-scaled (x/z / 8) conversion. | Implemented |
| 8 | Direction HUD | Compass heading (8-wind + degrees) with a scrolling cardinal strip and pitch readout. | Implemented |
| 9 | Potion HUD | Active status effects with amplifier levels and remaining-duration bars. | Implemented |
| 10 | Armor HUD | Armour points readout with per-piece durability percentages. | Implemented |
| 11 | FPS Display | Frame-rate readout with frame-time and a rolling FPS mini-graph. | Implemented |
| 12 | CPS Display | Clicks-per-second counters for attacks and item uses (rolling 1s window). | Implemented |
| 13 | Ping Display | Server latency readout with jitter and a rolling ping history graph. | Implemented |
| 14 | Server Information | Connected server address, online player count, dimension and ping at a glance. | Implemented |
| 15 | Session Statistics | Session counters: playtime, distance, blocks placed/broken, damage, kills/deaths and jumps. | Implemented |

## World (10)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Block Interaction | Shows targeted-block info and auto-uses interactable blocks (doors, buttons, chests...) while looking at them. | Implemented |
| 2 | Scaffold | Bridges automatically: places blocks beneath (and ahead of) you while you walk over gaps. | Implemented |
| 3 | Fast Place | Removes the item-use cooldown and (optionally) re-issues placement each tick while Use is held. | Implemented |
| 4 | Fast Break | Accelerates block breaking by issuing extra vanilla break-progress updates per tick. | Implemented |
| 5 | Reach Display | Live crosshair reach readout for blocks and entities, highlighted past your tolerance limit. | Implemented |
| 6 | Mining Assistant | Estimates block-break progress for the block you're mining and suggests the best tool for it. | Implemented |
| 7 | Ore Finder | Nearest-ores finder with a sorted distance list and through-wall markers (chunk scan). | Implemented |
| 8 | Block Overlay | Enhanced outline for the block under your crosshair with hit-face highlighting and coordinates. | Implemented |
| 9 | Schematic Viewer | Parses .litematic files from prestige/schematics/ and projects missing/matching blocks at your position. | Implemented |
| 10 | Building Assistant | Procedural building helper: builds floors/walls/rings/pillars from your anchor point and facing. | Implemented |

## Advanced (15)

| # | Module | Description | Status |
|---|---|---|---|
| 1 | Packet Diagnostics | Per-type outbound packet counts/rates (fed by the Connection mixin) with top-talkers list. | Implemented |
| 2 | Network Monitor | Connection health at a glance: packet rate, ping-derived quality rating and totals. | Implemented |
| 3 | Latency Monitor | Latency history graph with min/average/max/jitter statistics from live ping samples. | Implemented |
| 4 | Performance Monitor | Client performance readout: tick duration, FPS and rendered entity count with slow-tick warnings. | Implemented |
| 5 | Memory Monitor | JVM heap usage (used/total/max) with live bars and an optional manual GC trigger. | Implemented |
| 6 | Configuration Manager | Save/load/reset the full Prestige configuration (module states, keybinds, settings, friends, waypoints). | Implemented |
| 7 | Profile Manager | Five named configuration profiles (prestige/profile-N.json) saved/loaded independently from the main config. | Implemented |
| 8 | Theme Manager | Controls the Prestige accent colour and panel translucency used across the HUD and ClickGUI. | Implemented |
| 9 | Notification Manager | Toast notifications for module toggles, warnings and events (duration/cap configurable). | Implemented |
| 10 | Keybind Manager | Live list of every module keybind with duplicate-conflict highlighting (rebind in the ClickGUI). | Implemented |
| 11 | Command Manager | Prestige chat commands (.toggle/.bind/.friend/.waypoint/.preset/.config...) handled locally, never sent to the server. | Implemented |
| 12 | Event Logger | Rolling event log (toggles, damage, pops, packets) shown in the HUD and flushed to prestige/events.log. | Implemented |
| 13 | Crash Diagnostics | Captures module/core exceptions into prestige/crash-diagnostics.txt with a live last-crash readout. | Implemented |
| 14 | Module Search | Instant search across all 100 modules by name/description/category (edit Query here or with .search). | Implemented |
| 15 | Feature Presets | One-click curated module sets: PvP, Legit, Builder, Miner, Survival — or everything off. | Implemented |
