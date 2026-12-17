# StasisGame (Paper 1.21.11)

A 400x400 stasis PvP game. `/stasis start` sets it up; `/stasis end` puts **everything** back.

## Install
Drop `StasisGame-1.0.0.jar` into `plugins/` on a **Paper 1.21.11** server (Java 21) and restart.

## Commands (permission `stasis.admin`, ops by default)
| Command | What it does |
|---|---|
| `/stasis start` | Start, with the border centered on you (console: world spawn) |
| `/stasis start <x> <z> [world]` | Start centered on x z (`~` works) |
| `/stasis end` | End the game and restore everything |
| `/stasis status` | Alive players, chambers used, blocks tracked |
| `/stasis chamber <player>` | Teleport to a player's chamber (admin peek) |
| `/stasis pull <player>` | Trigger a player's chamber remotely |
| `/stasis reload` | Reload `config.yml` (applies to the next game) |

Give staff `stasis.exempt` to leave them out of the game.

## What `/stasis start` does
1. Saves every online player's real state: inventory, armor, offhand, XP, health, hunger, effects, game mode and position.
2. Sets the world border to **400x400**. The old border is saved.
3. Scatters each player to a random **surface** spot inside the border. The ground must be solid and dry (no water, lava, magma, cactus, etc.), and spots are kept apart.
4. Builds every player's **own stasis chamber** at a different random surface spot. Each chamber is a sealed soul-sand bubble column with the owner's ender pearl floating under an open trapdoor, an obsidian base, a name tag on top, and a **button** on the front.
5. Gives the kit:
   - Diamond armor: Protection IV, Unbreaking III and Mending. The boots also have Feather Falling IV.
   - Diamond sword (Sharpness IV) and diamond axe (Sharpness III).
   - Shield (Mending, Unbreaking III).
   - 16 golden apples, 3 Strength potions (8:00), 2 Speed potions (8:00) and 2 totems (one already in the offhand).
   - 3 water buckets, 4 TNT, 32 cobwebs, and flint and steel.
   - Extras: 8 ender pearls, 32 steak, 64 planks, 64 cobblestone.
   - Plus **5 random items** from the `random-items` list in `config.yml`.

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
See `config.yml`. It sets the border size, spacing, death mode, chamber protection, pull damage, extra items and the random item pool. The item format is `MATERIAL [amount] [enchant:level ...] [potion:type]`.
