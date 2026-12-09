# Null Arena — development project

This is a separate mod from Orbital TNT Cannon Survival, with its own build and mod ID. It is **not release-ready**. This is a server-side mod: vanilla clients do not install it. The cannon rod is a marked vanilla fishing rod. Build from this directory with Java 21: `./gradlew build`. The server requires Fabric Loader 0.19.5+, Fabric API 0.141.4+1.21.11, VexBot 3.2.0+mc1.21.11, Orbital+ 1.4.0+1.21.11, and Unstable Generation 1.0.7. These are not bundled.

## First experimental slice

`/null anvil rod` (operator level 2) gives a marked vanilla fishing rod. Aim at a block within 128 blocks and right-click to enqueue 45 vanilla falling anvils in three rotating rings, six spawns per tick globally. Anvils spawn 50 blocks above the target (limited by build height), fall under vanilla gravity, can hurt entities, and can alter terrain. The target area needs loaded chunks and open spawn positions; blocked/unloaded positions are skipped. It does not yet use a cast-and-reel bobber or Orbital+ rod linking. Normal fishing rods are unaffected. The cooldown is 30 seconds and queue limit four. This is not yet gameplay-tested.

Vanilla translated join announcements are suppressed (including renamed-player joins); leave announcements remain normal. Console logs remain intact; messages separately emitted by other mods may not be suppressed.

### Structure prototypes

- `/null anvil` builds a decorative 11×11 orbital-style anvil cannon machine 17 blocks ahead, at the executing player's feet height. It is not yet mechanically linked to the rod.
- `/null landmark spawn` is **destructive**: it places the user-supplied full above-ground NULL Capital capture, recolored in blue. It replaces or clears **every block** in a 348×226×348 volume beginning near the executor's height, with its center roughly 200 blocks ahead (chunk-aligned). Existing builds, containers and their contents in that volume are permanently deleted. It loads/generates chunks one at a time and runs over many ticks; it can take a long time and cause lag. If the server pauses when empty, construction pauses until a player returns; set `pause-when-empty-seconds=-1` in server.properties if it must continue without players. It refuses an out-of-border or out-of-height volume and stops if a player enters the active chunk. Other entities are not removed and may be harmed. Back up the world first. `/null landmark cancel` stops future work but **does not undo** changes; shutdown leaves a partial build. The schematic's entities, block-entity data (including inventories and sign text), and command blocks are not copied. The capture was made in Minecraft 26.2; block IDs and states are checked against 1.21.11, and a full build completed in a disposable server test; it has not yet been visually inspected in-game. It is not capturable yet.
- Both commands require operator level 2; console sources use their execution position and build south. The anvil machine still requires an empty loaded volume and never overwrites existing blocks.

### Experimental pearl cannon

`/null pearl rod` (operator level 2) gives a marked vanilla fishing rod. Right-click while facing the direction to fire; unlike the anvil rod, it does not aim at a block or cast a bobber. `/null pearl fire` is an operator command alternative. Both share the same cooldown and simulate a launcher firing a real player-owned vanilla ender pearl in the horizontal facing direction, with a high arc (approximately 80 blocks above launch in open air). This is **not a physical TNT/redstone machine** or an automatic guard deployment system. Obstacles can stop the pearl early, and vanilla impact teleportation and damage apply; there is no safe-landing guarantee. It has a 30-second per-player cooldown and four-flight server-wide cap. Flights are discarded on timeout (20 seconds), owner logout, death, dimension change, spectator mode or clean server stop. Vanilla player-owned pearls manage their own chunk loading while flying; abrupt crashes and restart recovery are untested. Test on a disposable world.

### New controls

- `/null help` lists the main command groups and warns about the destructive landmark.
- `/null guards roster [page]` lists up to ten members of your own squad per page, with rank and pending/lost state. It does not expose other owners' rosters.
- `/null guards formation none` resets your current squad to VexBot's default follow formation.
- `/null pearl arc low` selects a flatter, short-arc launch; `/null pearl arc high` restores the original high arc. This is per player, resets on logout/server stop and applies to the next launch. Both still obey the existing cooldown and vanilla impact behavior; low does not guarantee a safe landing.
- `/null anvil status` shows your queued strikes and remaining cooldown. `/null anvil cancel` removes your queued, not-yet-spawned portions only: anvils already spawned still fall, and the cooldown is unchanged. Because strikes normally finish queuing in under a second, cancellation must be quick.

These player commands require operator level 2 (except `/null help`).

### Five extra controls

All require operator level 2 and run as a player:

1. `/null kit soldier`, `/null kit general`, or `/null kit commander` gives the matching guard-style armor, shield and sword. It needs six empty main-inventory slots and does not equip them automatically.
2. `/null guards formation line|column|circle` chooses a VexBot follow formation for **your** active squad. The choice lasts for this squad activation; it applies to new recruits and when following resumes after combat. VexBot controls actual positioning.
3. `/null guards ceasefire` clears **your** squad's current target and returns it to following. New attacks can trigger retaliation again; VexBot controls movement and may still pursue independently.
4. `/null pearl status` reports your active launched pearls and remaining cooldown in seconds.
5. `/null pearl cancel` discards your still-flying launched pearls, preventing their impact teleport. It cannot undo a teleport that already happened and does not reset the cooldown or affect other players' pearls.

### Experimental Totem of Null guards

`/null totem` gives a marked vanilla Totem of Undying with Curse of Vanishing. Keep it anywhere in your carried inventory (including either hand) to summon actual VexBot guards. Containers such as ender chests and shulker boxes do not count. `/null count <integer>` or `/null guards count <integer>` sets 1–150 per holder (default 20); `/null guards enabled <true|false>` toggles them, `/null status` shows settings and the global total; `/null guards status` shows your squad’s active/pending count and losses, and `/null reload` reloads settings. Changes require operator access and are persisted in `config/null_arena.json`. Spawns are limited to four per tick and 300 globally; guards need clear, loaded ground near the holder.

Each holder has a separate squad, but all guards join the shared scoreboard team `null` with friendly fire disabled. If that team already exists, its friendly-fire setting is changed for **all** of its existing members. Guard-versus-guard targeting and damage are also blocked by the mod. Guards follow the holder and are ordered to attack a **player or VexBot** who damages the holder or is damaged by the holder. They try to throw vanilla splash healing and Turtle Master potions at an injured holder; potions can miss or affect nearby entities. When the marked totem actually pops, that holder's guards are removed in batches, not other squads. Removing all marked totems from the inventory, disconnecting, dying, or disabling guards retires the squad. If a marked totem pops, the old squad retires completely first; if another marked totem remains in the inventory, a new squad can then spawn. A normal totem popping does not trigger marked-totem cleanup. A killed or disconnected guard is not replaced during that squad activation; a new squad may be created after removing and reacquiring a marked totem, a pop with a spare totem, or reconnecting/restarting. Increasing the configured count can still add new slots.

Guards receive full netherite armor with Flow trim, Protection IV and Unbreaking III, plus an Unbreaking III/Mending shield. With a desired count of at least three when a squad starts, the first guard is a commander (quartz Flow chestplate), the second a general (redstone Flow chestplate), and the rest soldiers (netherite Flow). Smaller squads are soldiers. This distribution is assigned at recruitment, not retroactively when the count changes; rank is cosmetic and does not grant elytra, special weapons or command AI. The shield banner is an **approximation**; the [NULL wiki](https://unstable-universe-mc.fandom.com/wiki/NULL) does not specify its exact layers. The netherite sword is a gameplay choice, not a verified universal soldier weapon. VexBot's skin service attempts to apply the included plain black guard skin. It may upload this generated image to MineSkin to obtain a signed texture; the server needs network access, and clients must be able to load Minecraft skins. If the service fails, guards keep their normal VexBot skins and the server logs a warning. No existing skin file is overwritten. Shield use depends on VexBot AI and is not guaranteed.

This is experimental: mob targeting, safe cross-dimension following and comprehensive restart/crash recovery have not been verified. A world-local roster tracks names and UUIDs; recovery refuses to remove a bot without a matching ownership tag and UUID. If the server crashes during an asynchronous spawn, ownership may be uncertain and an orphan may require administrator attention. Back up the world and test on a disposable server first. `/null botcheck <name>` checks VexBot identity without changing the player. Vanilla clients can join without installing this mod.

## Not implemented yet

Orbital+ special totem integration, precision-targeted orbital pearl, landmark persistence and capture, and actual linking of the machine to the rod. Do not publish this prototype as fulfilling those requirements. Required IDs and versions were inspected from official artifacts. The actual dependency combination and public API behavior must pass dedicated-server integration testing; Unstable Generation is listed as singleplayer-only on its project page. The included capital comes from a user-supplied schematic; confirm permission before redistributing it outside this project.
