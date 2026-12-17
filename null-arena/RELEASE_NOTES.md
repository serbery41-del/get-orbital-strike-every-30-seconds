## Experimental server-side prototype

This is a separate mod from Orbital TNT Cannon Survival and is not feature-complete. Vanilla clients do not need to install it.

### WARNING: destructive landmark command

`/null landmark spawn` **deletes or replaces every block**, including buildings, chests, and their contents, in a **348 × 226 × 348 block volume** near the command's location. Its center is approximately 200 blocks ahead, aligned to chunks. It can generate or load chunks and cause significant lag. **Back up your world before using it.** `/null landmark cancel` stops future placement but does not undo damage, and a server shutdown leaves a partial build. Other entities are not removed and may be harmed.

The capital uses the user-provided schematic, with dark blocks changed to blue-toned blocks and the lowest terrain layers removed. Not every cave has been visually verified as removed. Source entities and block-entity data, including chest contents and sign text, are not copied. The complete structure was built in a disposable server test, but has not been visually inspected in-game. If the server pauses when empty, the build pauses too.

### Requirements

- Minecraft Java 1.21.11 and Java 21
- Fabric Loader 0.19.5 or newer and Fabric API 0.141.4+1.21.11 or newer
- VexBot **3.2.0+mc1.21.11**, Orbital+ **1.4.0+1.21.11**, and Unstable Generation **1.0.7**; these are not bundled.

### Available features

- Vanilla join announcements are silent; vanilla leave announcements are not suppressed. Messages emitted independently by other mods are unaffected.
- Both `/null ...` and `/nullarena ...` command prefixes are supported.

### New in 0.12.0-dev

- **Anti-infighting & friendly-fire elimination**: Multi-layer protection (`ServerPlayerEntity.attack` cancellation, `Entity.isTeammate` sweep-attack immunity, friendly knockback suppression, and active VexBot target policing) prevents NULL guards from hitting, sweeping, knocking back, or locking onto each other, their owner, or allies.
- **Spoke-style massive portal clusters & portal waves**: Default portal clusters now erupt in staggered multi-ring arrays of up to **10 Nether portals** (configurable from `1` to `24` via `/null portals cluster [count]`, plus `/null portals wave` to deploy your entire active squad out through surrounding portals at once), automatically bridging minor terrain slopes and restoring every block on `/null portals clear`.
- **Potions & End Stone in kits and guard loadouts**: `/null kit <soldier|general|commander>` and spawned NULL guards now carry **End Stone (`64x`–`128x`)** plus combat potions (**Splash Healing II**, **Strength II**, **Swiftness II**, **Long Fire Resistance**, **Splash Regeneration II**, and **Turtle Master II** for Generals/Commanders), and guards actively buff and self-heal in combat.
- **Disciplined forward-facing rear march & persistent right-flank Commander**: Out of combat, guards march neatly in formation behind you facing forward in your direction of travel instead of staring at you, while the **Commander (`_________`) always walks beside you on your right** even when switching formations (`default`, `ranks`, `line`, `column`, `circle`, `wedge`, `shieldwall`, `hold`).
- **Wither death sound on Totem of NULL pop**: Popping a Totem of NULL now plays the vanilla **Wither death sound** (`entity.wither.death`) with soul-fire & void smoke effects as your guards vanish.
- **Dream & Yearn Horn of NULL**: `/null horn` (`/null horn dream` or `/null horn yearn`) grants a Horn of NULL bound to the real vanilla **Dream** or **Yearn** goat horn instrument and plays its authentic horn blast when focusing enemies or rallying your squad.
- **One-step Totem recharge & squad dismiss**: Added `/null totem reset` to recharge spent Totems of NULL in your inventory/hands (and clear post-pop locks) and `/null guards dismiss` to cleanly retire an active squad.

### New in 0.11.0-dev

- **No random teleports to owner**: VexBot catch-up teleports are blocked so guards walk back on foot instead of snapping onto you; orbital pearl deployments, portal transit, and vanilla `/tp` commands remain allowed.
- **10-block proximity auto-attack**: Guards automatically attack non-allied survival/adventure players within 10 blocks (`18m` in `aggressive` stance, off in `passive` stance or during ceasefire), sparing the owner, all NULL guards, scoreboard teammates, and custom allies (`/null guards ally add|remove|list|clear`).
- **Single-use per Totem of NULL**: Each Totem of NULL activates a squad only once (`null_arena_totem_used`); once that squad is retired or wiped out, a fresh Totem of NULL is required. Popping a spent marked totem still banishes any currently active squad into the void.
- **Commander escort (`_________`)**: Every squad begins with a Commander who continuously walks right beside you (`right` or `left` via `/null custom commander <right|left>`).
- **Portals & combat reinforcement portal clusters**: Guards follow the totem holder through portals across dimensions, and when the owner is attacked while guards are distant or cross-dimension, a bounded non-destructive 3-portal cluster forms nearby to channel reinforcements (`/null portals status|cluster|auto|clear`).
- **Formation command improvements**: `/null guards formation` status readout, new `wedge`, `shieldwall`, and `hold` formations, and `/null guards formation spacing <tight|normal|wide>`.
- **Custom NULL features & fixes**:
  - **Horn of NULL** (`/null horn`) + `/null guards focus <player>` and `/null guards rally`.
  - **Custom Arsenal & Trim Hot-Swap** (`/null custom weapon <sword|axe|mace>`, `/null custom trim <default|netherite|quartz|redstone|amethyst|diamond|emerald|lapis>`, `/null custom status`).
  - **Squad Stances & Ally Roster** (`/null guards stance <escort|aggressive|passive|hold>`, `/null guards ally ...`).
  - **Fixes**: Guard-relative 24m target validation for long-range orbital pearl drops, shield-blocked hit retaliation, and a 10-second truce window on `/null guards ceasefire`.

### New in 0.10.0-dev

- Tab list entries are hidden for everyone, while player profiles remain available to the client. Join announcements remain silent and leave announcements remain normal.
- Your active guards stay when you put away the marked totem. When it actually pops, verified guards are removed after simulated “fell out of the world” announcements; a spare totem cannot immediately rearm the squad. Remove all carried marked totems and reacquire one to rearm.
- NULL-inspired commander, general and randomized soldier names replace role-prefix names for newly recruited guards; legacy roster entries remain supported.
- The marked pearl rod aims at a block and launches real guard-owned ender pearls from overhead to deploy up to 64 current guards. This is a bounded simulation, not a physical redstone cannon. Projectiles can hit obstacles, cause vanilla pearl damage and land unsafely; VexBot may return guards to the holder. `/null pearl arc` is removed because the new orbital deployment no longer fires a personal travel pearl.
- Test on a disposable server. See README for limits, recovery and destructive landmark warning.

### New in 0.9.0-dev

- Guards call their own squad to defend them from player attackers; newly recruited guards receive an active defense order. Orders expire after 15 seconds or when their target dies, disconnects, becomes a spectator, changes dimension, or moves over 48 blocks from the owner. VexBot controls pathfinding and can still pursue independently.
- New usernames show the rank (`NULL_C_`, `NULL_G_`, or `NULL_S_`) with a random suffix, while old `NG` roster entries remain valid. Ranks are still cosmetic.
- Vanilla joins remain silent while vanilla leave messages are broadcast normally.

### New in 0.8.0-dev

- `/null help` lists the command groups and the landmark warning.
- `/null guards roster [page]` displays your own squad's names and ranks, ten per page; `/null guards formation none` restores default follow formation.
- `/null pearl arc low|high` changes your next pearl's trajectory. Each player has an independent setting that resets on logout or server stop; vanilla impacts and cooldowns still apply.
- `/null anvil status` shows your strike queue and cooldown; `/null anvil cancel` stops your queued, unspawned anvils only. Already spawned anvils still fall and the cooldown is not reset. Strikes normally finish queuing in under a second.
- The vanilla-client test now uses a nearby spectator for anvil visibility and logs strike positions; the previous observer intermittently missed falling-block packets. This is a test improvement, not proof all client visibility issues are fixed.

All new controls except help require operator level 2 and a player.

### New in 0.7.0-dev

- `/null kit soldier|general|commander` gives a matching NULL armor, sword and shield kit if you have six empty inventory slots.
- `/null guards formation line|column|circle` changes your squad's VexBot follow formation for the current squad activation.
- `/null guards ceasefire` clears your squad's current attack and returns it to following; new attacks can trigger retaliation, and VexBot may still pursue independently.
- `/null pearl status` shows your active flights and cooldown.
- `/null pearl cancel` discards your in-flight pearls without changing the cooldown; it cannot reverse an impact that already happened.

These commands require operator level 2 and a player. Kits and shields match the existing experimental guard equipment; formations rely on VexBot behavior.

### Existing features

- `/null anvil` constructs a decorative cannon; `/null anvil rod` gives a marked rod that fires falling anvils where aimed.
- `/null totem` gives a marked vanilla totem with Curse of Vanishing. Carry it anywhere in your inventory to summon a real VexBot squad: default 20, maximum 150 per holder and 300 globally. Nested containers and ender chests do not count.
- With three or more desired at squad activation, the first guard is a quartz-Flow-chestplate commander, the second a redstone-Flow-chestplate general, and the remainder netherite-Flow soldiers. Smaller squads are soldiers; rank is cosmetic and assigned on recruitment. All guards wear netherite armor with Flow trim, Protection IV and Unbreaking III, and shields with Unbreaking III and Mending, based on the [NULL wiki](https://unstable-universe-mc.fandom.com/wiki/NULL). The shield banner is an approximation; the wiki does not specify its exact layers. VexBot's skin service attempts to apply an included black skin and may upload the generated image to MineSkin for a signed texture. Network/service failures leave normal skins and log a warning. Shield use depends on VexBot AI and is not guaranteed.
- `/null pearl rod` gives a marked fishing rod; right-click to fire. `/null pearl fire` is an operator command alternative. Both share a cooldown and launch a real player-owned vanilla ender pearl in your facing direction, on a high arc, with vanilla teleport and impact damage. This is a simulated command-driven launcher, not a redstone/TNT machine or automatic reinforcement delivery. Obstacles can stop the pearl early; no safe landing is guaranteed. Cooldown 30 seconds; maximum four flights; timeout 20 seconds. Flights are discarded on logout, death, dimension change, spectator mode or clean shutdown.
- All guards join the shared scoreboard team `null`, with friendly fire disabled and guard-versus-guard targeting/damage blocked. An existing team named `null` is reused and its friendly-fire setting is changed for all members. Killed or disconnected guards are not replaced during that squad activation. Removing and reacquiring a totem, a pop with a spare, reconnecting or restarting can create a new squad; increasing the count can add new slots.
- Guards follow, retaliate against player/VexBot attackers and assist when the holder hits one. Injured holders get attempted splash healing and Turtle Master support. Potions can miss or affect others.
- Popping the marked totem removes that holder's squad, not other owners' squads. If a spare marked totem remains in the inventory, a replacement squad can spawn after the old one has retired. Removing all marked totems, disconnecting or disabling guards also retires the squad. `/null count` or `/null guards count` sets the desired count; `/null guards status` reports your squad, while `/null guards enabled`, `/null reload`, and `/null status` configure/report global settings.
- A real-server and vanilla-client test exercised two owners, inventory storage, guard spawn/removal and replacement after a pop with a spare totem, potion effects, and pearl impact/teleport and cooldown. This remains experimental: cross-dimension follow, mob targeting, large squads and crash recovery are not fully tested. If a server crashes during asynchronous spawning or loses bot ownership tags, an orphan may require administrator attention.

### Not implemented

Precision-targeted orbital pearls, physical pearl cannon, automatic reinforcement deployment, landmark capture, VexBot landmark AI and Orbital+ special totem integration. Guards currently target players and VexBots, not mobs. The cannon structure is not linked to its rod.
