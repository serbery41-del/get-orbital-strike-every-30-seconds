# StasisGame (Paper 1.21.11)

A 700x700 stasis PvP game with a shrinking border and a winner's reward. `/stasis start` sets it up; `/stasis end` puts **everything** back.

## Install
Drop `StasisGame-1.1.0.jar` into `plugins/` on a **Paper 1.21.11** server (Java 21) and restart.

## Commands (permission `stasis.admin`, ops by default, except `/stasis reward`)
| Command | What it does |
|---|---|
| `/stasis start` | Start, with the border centered on you (console: world spawn) |
| `/stasis start <x> <z> [world]` | Start centered on x z (`~` works) |
| `/stasis end` | End the game and restore everything |
| `/stasis status` | Alive players, chambers used, blocks tracked |
| `/stasis chamber <player>` | Teleport to a player's chamber (admin peek) |
| `/stasis pull <player>` | Trigger a player's chamber remotely |
| `/stasis reload` | Reload `config.yml` (applies to the next game) |
| `/stasis reward [1\|2\|3]` | **Winner:** reopen the reward dialog, or pick directly by number (permission `stasis.reward`, everyone by default) |
| `/stasis reward choose <player> <1\|2\|3>` | Admin/console: pick for a winner |

Give staff `stasis.exempt` to leave them out of the game.

## What `/stasis start` does
1. Saves every online player's real state: inventory, armor, offhand, XP, health, hunger, effects, game mode and position.
2. Sets the world border to **700x700**. The old border is saved.
3. Scatters each player to a completely random **surface** spot anywhere inside the border (fresh randomness every game, player order shuffled). The ground must be solid and dry (no water, lava, magma, cactus, etc.), and spots are kept at least 60 blocks apart.
4. Builds every player's **own stasis chamber** at a different random surface spot, at least **150 blocks from where that player starts** (and 30 from other chambers and players). Each chamber is a sealed soul-sand bubble column with the owner's ender pearl floating under an open trapdoor, an obsidian base, a name tag on top, and a **button** on the front.
5. Gives the kit:
   - **Random armor**: the worst any piece can be is diamond with Protection II. Each piece rolls Protection II or III, one random piece is always **netherite**, and each other piece has a 20% chance to be netherite too. Every piece has Unbreaking III and Mending, and the boots also have Feather Falling IV. Change this under `armor:` in `config.yml`.
   - Diamond sword (Sharpness IV) and diamond axe (Sharpness III).
   - Shield (Mending, Unbreaking III).
   - 16 golden apples, 3 Strength potions (8:00), 2 Speed potions (8:00) and 2 totems (one already in the offhand).
   - 3 water buckets, 4 TNT, 32 cobwebs, and flint and steel.
   - **32 Bottles o' Enchanting** (XP, repairs the Mending gear) and **16 wind charges**.
   - Extras: 8 ender pearls, 32 steak, 64 planks, 64 cobblestone.
   - Plus **12 random items** (all different) from the 36-item `random-items` list in `config.yml`.
   - Plus the winner's bonus, if this player won the previous game and picked one (see below).

## Shrinking border
**5 minutes** after the start (a warning comes 30 seconds before), the border shrinks from 700x700 to **100x100** over 5 minutes. Chambers left outside the border stop working, and respawns (`on-death: respawn`) stay inside it. All of this is set under `border-shrink:` in `config.yml`, and `/stasis end` puts the original border back.

## Winner's reward
When someone wins (last one alive), they get a **dialog** with **3 different items** picked at random from the **40-item** `reward-items` list and choose one. The pick is an advantage for the **next game only**: it is added to their starting kit when the next game starts and disappears with the kit when that game ends. It never goes into their real inventory, and it never carries over to a second game. An offer that's still unpicked when the next game starts expires. If they close the dialog, `/stasis reward` (or the clickable chat message) reopens it, and `/stasis reward 2` picks directly. Open offers and saved picks are kept in `plugins/StasisGame/rewards.yml`, so they survive restarts. The dialog needs a 1.21.6+ client, which a 1.21.11 server requires anyway.

## Chambers
Anyone who finds a chamber can press its button. The trapdoor closes, the pearl is gone, and the **owner is pulled to the chamber**, like a real stasis. Each chamber works **once**. Chambers can't be broken, blown up or pushed by pistons.

The floating pearl is a display entity, and the plugin does the teleport itself. That makes it reliable even if the owner relogged or the chamber's chunk was unloaded, which real thrown pearls don't handle well.

## What `/stasis end` restores
- Every block changed inside the arena during the game (padded by 24 blocks), set back to its pre-game state. That includes chambers, placed and broken blocks, TNT craters, water and lava, fire, and chest contents.
- The border.
- Every player's real inventory, stats, effects, game mode and location.
- Drops, primed TNT and projectiles in the arena are cleared.
- Players who are **offline** at the end are restored when they next join.
- If the server **stops** mid-game, the game is ended and restored on shutdown.
- If the server **crashes**, the next start restores blocks and the border from `plugins/StasisGame/session.yml`, and players are restored when they join. Chest contents changed during the game can't be recovered after a crash; only the block itself comes back.

## Deaths
`on-death: spectate` (default): dead players spectate, and the last one alive wins. `respawn`: they come back at a random spot with a fresh kit.

## Config
See `config.yml`. It sets the border size, spacing, death mode, chamber protection, pull damage, extra items, the random item pool, the reward pool and the border shrink. The item format is `MATERIAL [amount] [enchant:level ...] [potion:type]`.
