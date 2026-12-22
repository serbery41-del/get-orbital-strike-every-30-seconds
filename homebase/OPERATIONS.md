# Homebase 1.1.0: Operations Pack

Paper 1.21.11+ · one JAR · local storage only · no licence checks, no slot caps · no network calls unless you switch on Discord bridge or /skin lookups.
Decisions in this pack are **recommendations for a Lifesteal + Bliss + Unstable season**. Every one of them is a switch or a setting in `/homebase`.

---

## 1. Executive Architecture Summary

**One plugin, nothing running that you didn't switch on.**
* Every feature is a module.
* `Modules` only builds a module and registers its listeners, tasks, commands and `/homebase give` items while the module is switched on.
* `Mod.stop()` unregisters all of it, so an OFF feature costs zero CPU and zero event handlers.
* Shared services start lazily:
  * the item-ban listener exists only while some item is banned
  * the bot tick exists only while a bot exists
  * the edit queue exists only while an edit is running
  * the stacking resolver exists only while an SMP mode is on

| Layer | What it is | Notes |
|---|---|---|
| Panel | Native Paper dialogs (`/homebase`, admins only) | Sidebar (dark panel, purple accent, item pictures): Home · Combat 34 · Items 17 · World 37 · Players 32 · Staff 36 · Plugins 9 · Kits 161 · Bosses 3. Home has search, favourites, Menu Look (accent colour), Look up (a player's trust list, cooldowns and SMP state), Help and Reload. Each feature page has an on/off switch plus typed inputs (numbers are range-checked). Mode pages use the mode's colour. |
| Player pages | `/kit rules` dialog | Read-only server rules, active modes in plain words, per-mode Bans pages and the server ban list. No config keys or admin text. |
| Registry | 171 entries | All built: 161 from 1.0 (the 44 former Coming soon entries are now real) + 10 new in 1.1 (kits, respawn_kit, bot_kits, vexbot, duels, mob_heads, trash, portable_crafting, death_coords, bounties). |
| Kits | `KitLibrary` | 161 kits imported from KIts.zip (resources/kits) + kits saved in game. Admin Kits area in the panel; players use `/kits`. |
| VexBot | `VexBridge` | When VexBot (by Vortexal2, All Rights Reserved, not bundled) is installed, `/bot`, armies and Totem of Null guards are VexBot bots driven by its console commands. Otherwise Homebase's Mannequin bots are used. |
| Settings | `config.yml` → `features.<id>.<key>` | Every save first snapshots the config to `backups/config/`, so `/homebase rollback <#>` can restore it. |
| Data | `data.yml` (async autosave) | Homes, hearts, energy, Elo, punishments, trust. Addresses are stored only as salted SHA-256 hashes. |
| Modes | 9 `Mode` modules + `Resolver` | Section 2 |
| Bots | `BotService` | Mannequin bodies, one tick task, round-robin with a ms budget |
| World Edit | `EditQueue` | Every edit shares ≤30 ms/tick (hard cap, enforced 2 ms early) |
| Schematics | Pure-Java `.litematic` reader (sparse) | Null Capital bundled: 348×333×348, 1,735,752 blocks |

**How the stacking resolver works:**
* **Damage:** each mode's multiplier is multiplied together, then clamped to ±`max_damage_percent`.
* **Potion effects:** when several modes give the same effect, the strongest wins and levels never add. They are capped at `max_effect_level`.
* **Hearts:** Lifesteal owns the base heart count, so other modes' bonus hearts are ignored. Set `health_owner=shared` to let them add up to `max_hearts`.
* **Snowball guard:** a kill gives no rewards if the killer's power is ≥`power_gap` above the victim's, or if it's the same victim within `farm_cooldown_minutes`. The victim loses nothing either, so there's no reason to farm alts.
* **Bans:** most restrictive wins. An item banned by any source is banned.
* **Priority list:** sets the order modes show up in tab and in the docs.
* **Seasonal rotation (optional):** swaps the active modes every N weeks.

**What CI verified** (real Paper 1.21.11 build 133, two boots):
* 12 unit tests passed.
* The in-game self-test passed 15/15, then 14/14 after the restart.
* Every feature was switched on and off.
* 171 dialogs were built.
* A World Edit sphere and undo peaked at 28.0 ms/tick, with 0 ticks over the cap.
* Null Capital parsed in full.
* Five bot archetypes ticked.
* All nine modes stacked and stayed on after the restart.

**Not verified:** clicking the dialogs in a real client, and real-player PvP.

**Trade-offs we chose:**
* **Dialog GUI, not chest menus.** It looks like the reference and has real text and number inputs, but it needs a 1.21.6+ client.
* **Mannequin bots, not fake players.** They're cheap and need no packets or NMS, but they don't show in the tab list and don't count as players.
* **Schematics restore blocks only.** Sign text and chest contents are skipped, which keeps the reader safe and small.

---

## 2. SMP Mode Matrix

| Mode | Core loop | Kill / death | Stacks with | Conflicts and how they resolve | Loadout |
|---|---|---|---|---|---|
| **Lifesteal** | Hearts are the stake; `/withdraw` turns hearts into items; craftable hearts | +1 heart / −1 heart (PvP only); 0 hearts → spectator | Everything | **Owns hearts:** Bliss Life/Astra and Level bonus hearts are ignored. Bans god apples. | **TUNED** (start 10, max 15) |
| **Bliss** | Carry 1 gem for a passive. Tier 2 adds a right-click ability. Energy 0–10. | +1 energy / −1 energy; 0 energy → gem goes dark | Lifesteal, Unstable, Trim, Ranked | Energy above 5 adds up to +10% damage, below 5 removes it. This counts toward the damage cap. Life gem hearts are ignored under Lifesteal. | **TUNED** |
| **Unstable** | One-use strike rods (nuke, stab, dogs, 100-block reach); Totem of Null (the only source of Null: carry it and Null guards you; when it pops Null is gone); Trader; 7 cannon rods (pearl, wither, mob, arrow, orbital arrow, ender pearl, wind charge; no cooldown); 6 maps | — | All | Strike TNT is capped per explosion and by `nuke_tnt`. The 18-damage hit cap keeps a nuke from one-shotting someone at full health. Every rod has one use and no cooldown by default. Strikes come from admins or events and from the Trader (nether star + 16 emerald blocks each). | **TUNED** |
| **Ranked** | Elo with tiers: Bronze, Silver, Gold, Platinum, Diamond, Netherite | Elo change | All | **Elo always updates**, even when the snowball guard blocks loot. Bans crystals + anchors, which is our crystal decision. | **TUNED** |
| **Trim** | Each trim pattern gives a perk; 4 pieces of one pattern give level II | — | All | Strength, resistance, invisibility and saturation stay at level I even with a full set. Silence and Host need a full set. | **ON** |
| Strength | ±1 level per kill/death, ±6% damage each | ±1 | — | Stacks damage on top of Bliss energy and hits the cap constantly | OFF |
| Infuse | Carry 1 infusion (level I); spark it to level II | — | — | Same "carried item" economy as Bliss gems. Pick one. | OFF |
| Glitch | Random glitch every N minutes (levitate, shuffle, phase, nausea, timeskip, swap, gravity) | — | — | Phases stay short and inside the border. Fun but tiring for every-day play. | OFF (events) |
| Level | Points from kills, mobs and ores; level L needs 25·L² | +50 per kill / −10% of points | — | Its bonus hearts are ignored under Lifesteal, leaving only haste, speed and resistance | OFF |

Mechanics marked *original Homebase design* in the source (Bliss gems, Glitch events, Infuse, Trim perks, Level curve) are our own designs, inspired by public SMP series. They are not copies.

**Stacking settings for this season:**
* `max_damage_percent=130`
* `max_effect_level=2`
* `max_hearts=20`
* `snowball_guard=true`
* `power_gap=6`
* `farm_cooldown_minutes=20`
* `health_owner=lifesteal`
* `rotation=false`

**⚠ Snowball warning: Lifesteal + Bliss + Unstable.** This is the riskiest trio. A winner gains hearts **and** energy, which means more damage. Strikes then let one player wipe a base.

Our counters:
1. The snowball guard is ON with a tight gap of 6. Power counts:
   * Lifesteal: (hearts − 10) ÷ 2
   * Bliss: (energy − 5) × 0.5
   * Ranked: (Elo − 1000) ÷ 200
2. The damage cap is 130%.
3. Each hit is capped at 18 damage.
4. Strikes have no cooldown; limit them by how many rods you hand out. TNT is capped at 150.
5. Pearl cannons are blocked.

**If one player still runs away with it:** announce a bounty event with the Bot armies, or end the season with Border shrink.

**⚠ Mace, spear and crystal decision:**
* **Maces:** capped, not banned. They're a one-time craft, so only one exists on the server, with a 14-damage cap and a 5 s cooldown.
* **Spears:** capped at 12.
* **Crystals and anchors:** banned through Ranked. Crystal PvP outclasses everything else and, combined with heart loss, makes fights unwinnable for newer players. Players can't respawn the dragon while Ranked is on, so turn Ranked off for a dragon event.

---

## 3. Loadout for all 171 features

Legend:
* **ON:** on with default settings.
* **TUNED:** on with the listed settings. (Rows marked TUNED with "OFF until…" or "events only" are switched on only for that window.)
* **OFF:** switched off.

**Totals:** 80 ON · 37 TUNED · 54 OFF (= 171). Every entry is built in 1.1; nothing is Coming soon.

### Combat (34)

| # | Feature | id | Default | **Loadout** | Settings / reason |
|---|---|---|---|---|---|
| 1 | Practice bots | `bots` | on | **TUNED** | max_bots=24, budget_ms=4 · practice arena + events |
| 2 | Bot armies | `bot_armies` | on | **TUNED** | army_cap=30, mspt_limit=35 · events only |
| 3 | Totem cooldown | `totem_cooldown` | off | **TUNED** | seconds=10 · stops totem-chaining in Lifesteal fights |
| 4 | Totem limit | `totem_limit` | off | **TUNED** | max=2 |
| 5 | No totems | `no_totems` | off | **OFF** | too harsh with heart loss |
| 6 | Pearl cooldown | `pearl_cooldown` | on | **ON** | 3 s |
| 7 | Pearl cannons | `pearl_cannon` | on | **ON** | mode=block, max_distance=160 · cross-map pearl raids snowball Lifesteal |
| 8 | Mace ban | `mace_ban` | off | **OFF** | capped instead of banned |
| 9 | Mace damage cap | `mace_damage_cap` | on | **TUNED** | cap=14 |
| 10 | Mace cooldown | `mace_cooldown` | off | **TUNED** | seconds=5 |
| 11 | Spear ban | `spear_ban` | off | **OFF** | capped instead of banned |
| 12 | Spear damage cap | `spear_damage_cap` | off | **TUNED** | cap=12 |
| 13 | Netherite ban | `netherite_ban` | off | **OFF** | progression goal |
| 14 | Elytra ban | `elytra_ban` | off | **OFF** | travel matters on a 6k map; blocked in combat instead |
| 15 | Crystal ban | `crystal_ban` | off | **OFF** | redundant: Ranked mode already bans crystals + anchors |
| 16 | Crystal damage cap | `crystal_damage_cap` | on | **ON** | cap=20 · fallback if Ranked is switched off |
| 17 | Anchor bombing off | `anchor_ban` | on | **ON** |  |
| 18 | Bed bombing off | `bed_bombing_off` | on | **ON** |  |
| 19 | TNT minecart ban | `tnt_minecart_ban` | on | **ON** |  |
| 20 | Combat log | `combat_log` | on | **ON** | 20 s, punish=kill, broadcast |
| 21 | No commands in combat | `combat_commands` | on | **ON** |  |
| 22 | No elytra in combat | `combat_elytra` | on | **ON** |  |
| 23 | PvP off | `no_pvp` | off | **OFF** |  |
| 24 | Damage limit | `max_damage` | off | **TUNED** | cap=18 · no one-shots from strike TNT or stacked buffs |
| 25 | Golden apple cooldown | `gapple_cooldown` | off | **TUNED** | seconds=10 |
| 26 | God apple ban | `god_apple_ban` | on | **ON** |  |
| 27 | Wind charge cooldown | `wind_charge_cooldown` | off | **OFF** |  |
| 28 | Kill streaks | `kill_streaks` | on | **ON** |  |
| 29 | New player protection | `newbie_protection` | on | **TUNED** | minutes=60 |
| 30 | Knockback tuning | `knockback` | off | **OFF** | vanilla knockback is fine for this season |
| 31 | 1.8-style PvP | `legacy_pvp` | off | **OFF** | 1.9+ combat suits maces and spears |
| 32 | Shield tuning | `shield_tuning` | off | **OFF** | vanilla shield timing |
| 33 | VexBot bots | `vexbot` | on | **ON** | uses VexBot for bots if you install it; Homebase bots otherwise |
| 34 | Duels | `duels` | off | **ON** | kit=pvp_smp · fair 1v1s without losing gear |

### Items & Recipes (17)

| # | Feature | id | Default | **Loadout** | Settings / reason |
|---|---|---|---|---|---|
| 1 | Banned items | `banned_items` | on | **ON** |  |
| 2 | Item limits | `item_limits` | on | **ON** |  |
| 3 | Enchant limits | `enchant_limits` | on | **ON** |  |
| 4 | Disabled recipes | `disable_recipes` | off | **OFF** |  |
| 5 | One-time crafts | `one_time_crafts` | on | **ON** |  |
| 6 | Potion limits | `potion_limits` | on | **ON** |  |
| 7 | No mending | `mending_off` | off | **OFF** |  |
| 8 | Durability | `durability` | off | **OFF** |  |
| 9 | No netherite upgrades | `netherite_upgrade_off` | off | **OFF** |  |
| 10 | Tipped arrow ban | `tipped_arrow_ban` | off | **OFF** |  |
| 11 | Shulker limit | `shulker_limit` | off | **OFF** | storage is fine; item_limits covers PvP items |
| 12 | Recipe editor | `recipe_editor` | off | **OFF** | switch on while you design recipes |
| 13 | Custom crafts | `custom_crafts` | off | **OFF** | no extra recipes this season |
| 14 | Anvil cost cap | `anvil_cost_cap` | off | **TUNED** | cap=39 · no "Too expensive!" on mended gear |
| 15 | Dupe patches | `dupe_patches` | on | **ON** | storage carts + book size |
| 16 | SMP item pictures | `item_pictures` | off | **OFF** | needs your own resource pack |
| 17 | Loot tables | `loot_tables` | off | **TUNED** | remove=ENCHANTED_GOLDEN_APPLE, add empty · god apples stay banned |

### World (37)

| # | Feature | id | Default | **Loadout** | Settings / reason |
|---|---|---|---|---|---|
| 1 | World Edit | `world_edit` | on | **ON** |  |
| 2 | Schematics | `schematics` | on | **ON** |  |
| 3 | Pregen | `pregen` | on | **TUNED** | radius=190 chunks, parallel=4 · run once before opening |
| 4 | Gamerules | `gamerules` | on | **ON** |  |
| 5 | World border | `world_border` | off | **TUNED** | size=6000, centre 0,0 |
| 6 | Border shrink | `border_shrink` | off | **OFF** | season finale only (target=500, minutes=60) |
| 7 | Vein miner | `vein_miner` | off | **TUNED** | ON, max=32, sneak=true |
| 8 | Tree feller | `tree_feller` | off | **TUNED** | ON, max=128, sneak=true |
| 9 | Villager trading off | `villager_no_trade` | off | **OFF** |  |
| 10 | Mob cap per chunk | `mob_cap` | on | **ON** |  |
| 11 | No phantoms | `no_phantoms` | off | **ON** |  |
| 12 | No creeper grief | `no_creeper_grief` | off | **OFF** |  |
| 13 | No enderman grief | `no_enderman_grief` | off | **ON** |  |
| 14 | No ghast grief | `no_ghast_grief` | off | **OFF** |  |
| 15 | No wither building | `no_wither_build` | off | **OFF** |  |
| 16 | End closed | `end_disabled` | off | **TUNED** | ON until End opening day, then OFF |
| 17 | Nether closed | `nether_disabled` | off | **OFF** |  |
| 18 | No crop trampling | `crop_trample_off` | on | **ON** |  |
| 19 | No ice melt | `ice_melt_off` | off | **OFF** |  |
| 20 | No fire spread | `fire_spread_off` | off | **ON** | strike TNT + fire spread = server-wide burns |
| 21 | Random teleport | `random_tp` | off | **TUNED** | ON, radius=2500, cooldown=600 |
| 22 | Weather lock | `weather_lock` | off | **OFF** |  |
| 23 | Ground item cleanup | `ground_item_cleanup` | off | **TUNED** | ON, minutes=10, warn=true |
| 24 | Broken worlds | `broken_worlds` | off | **ON** | Unstable: farlands / shattered / null / warfront / kingdom / skylands |
| 25 | Villager discount cap | `villager_discount_cap` | off | **TUNED** | max_percent=50 · stops 1-emerald mending books |
| 26 | Villager mover | `villager_mover` | off | **ON** | moving traders to a hall is a chore otherwise |
| 27 | End opening timer | `end_open_timer` | off | **TUNED** | opens_at = week 2 of the season |
| 28 | Spawn region | `spawn_region` | off | **TUNED** | radius=48 · safe spawn |
| 29 | Mob stacking | `mob_stacking` | off | **OFF** | vanilla farms expect single mobs |
| 30 | Hopper limiter | `hopper_limiter` | off | **TUNED** | per_chunk=64 |
| 31 | Redstone limiter | `redstone_limiter` | off | **ON** | 2000 updates/s per chunk |
| 32 | Spawner pickup | `spawner_pickup` | off | **OFF** | spawner moving breaks progression |
| 33 | Chunk loaders | `chunk_loaders` | off | **OFF** | admins only, when needed |
| 34 | Custom ores | `custom_ores` | off | **OFF** | vanilla ore rates |
| 35 | Fast leaf decay | `fast_leaf_decay` | on | **ON** |  |
| 36 | Structure toggles | `structure_toggles` | off | **OFF** |  |
| 37 | Mob heads | `mob_heads` | off | **OFF** |  |

### Players (32)

| # | Feature | id | Default | **Loadout** | Settings / reason |
|---|---|---|---|---|---|
| 1 | Homes | `homes` | on | **TUNED** | max=2 · fewer safe bases, more conflict |
| 2 | Spawn | `spawn` | on | **ON** |  |
| 3 | Teleport requests | `tpa` | on | **ON** |  |
| 4 | Back | `back` | off | **OFF** | /back to your death point undoes Lifesteal risk |
| 5 | Trust list | `trust` | on | **ON** |  |
| 6 | Nicknames | `nicknames` | off | **OFF** |  |
| 7 | Death chests | `death_chests` | on | **TUNED** | unlock_minutes=10 |
| 8 | Tab list | `tab_list` | on | **ON** |  |
| 9 | Join message | `join_message` | on | **TUNED** | see Section 5 |
| 10 | Quit message | `quit_message` | on | **ON** |  |
| 11 | MOTD | `motd` | on | **TUNED** | see Section 5 |
| 12 | First join kit | `first_join_kit` | off | **TUNED** | ON, STONE_SWORD:1, BREAD:16, OAK_LOG:16 |
| 13 | Keep XP | `keep_xp` | off | **OFF** |  |
| 14 | Hide death messages | `hide_death_messages` | off | **OFF** |  |
| 15 | Player heads | `player_heads` | off | **ON** | Lifesteal trophies |
| 16 | Sleep percentage | `sleep_percentage` | on | **ON** |  |
| 17 | Chat format | `chat_format` | off | **ON** |  |
| 18 | Playtime | `playtime` | on | **ON** |  |
| 19 | Coordinates HUD | `coords_hud` | off | **OFF** |  |
| 20 | Overhead nicknames | `overhead_nicks` | off | **OFF** | only with Nicknames on |
| 21 | /skin | `skin` | off | **OFF** | offline skin lookups would call Mojang |
| 22 | Teams | `teams` | off | **ON** | max_size=6, friendly_fire=false · matches the trust list |
| 23 | AFK | `afk` | on | **ON** | 5 min, no kick |
| 24 | Sit | `sit` | on | **ON** |  |
| 25 | Sidebar scoreboard | `scoreboard` | off | **ON** | kills, deaths, TPS |
| 26 | Welcome book | `welcome_book` | off | **ON** | points new players at /kit rules |
| 27 | Player shops | `player_shops` | off | **ON** | max_shops=5 · diamond economy |
| 28 | Private vaults | `private_vaults` | off | **TUNED** | vaults=1, rows=3 · keeps loot raidable |
| 29 | Trash | `trash` | on | **ON** |  |
| 30 | Portable crafting | `portable_crafting` | off | **OFF** | tables are part of base building |
| 31 | Death coordinates | `death_coords` | on | **ON** |  |
| 32 | Bounties | `bounties` | off | **ON** | currency=DIAMOND, min=5 |

### Staff (36)

| # | Feature | id | Default | **Loadout** | Settings / reason |
|---|---|---|---|---|---|
| 1 | Bans | `bans` | on | **ON** |  |
| 2 | Mutes | `mutes` | on | **ON** |  |
| 3 | Kicks | `kicks` | on | **ON** |  |
| 4 | Warnings | `warnings` | on | **ON** |  |
| 5 | Punishment history | `history` | on | **ON** |  |
| 6 | Vanish | `vanish` | on | **ON** |  |
| 7 | Staff mode | `staff_mode` | on | **ON** |  |
| 8 | Freeze | `freeze` | on | **ON** |  |
| 9 | Invsee | `invsee` | on | **ON** |  |
| 10 | Endersee | `endersee` | on | **ON** |  |
| 11 | Grief log | `grief_log` | on | **ON** |  |
| 12 | X-ray alerts | `xray_alerts` | on | **ON** |  |
| 13 | Command spy | `command_spy` | off | **ON** |  |
| 14 | Staff chat | `staff_chat` | on | **ON** |  |
| 15 | Chat filter | `chat_filter` | off | **TUNED** | ON, mode=censor, your word list |
| 16 | Slow chat | `slow_chat` | off | **OFF** |  |
| 17 | Clear chat | `clear_chat` | on | **ON** |  |
| 18 | Announcements | `announcements` | off | **TUNED** | ON, minutes=15, see Section 5 |
| 19 | Broadcast | `broadcast` | on | **ON** |  |
| 20 | Maintenance mode | `maintenance` | off | **OFF** |  |
| 21 | Alt alerts | `alt_alerts` | on | **ON** |  |
| 22 | Command blocker | `command_blocker` | on | **ON** |  |
| 23 | Staff list | `staff_list` | on | **ON** |  |
| 24 | Lag report | `lag_report` | on | **ON** |  |
| 25 | Backups | `backups` | on | **TUNED** | hours=6, worlds=true, keep=8 |
| 26 | Anti-cheat: fly | `anticheat_fly` | off | **ON** | alerts only (setback=false) |
| 27 | Anti-cheat: reach | `anticheat_reach` | off | **ON** | alerts only |
| 28 | Anti-cheat: speed | `anticheat_speed` | off | **ON** | alerts only |
| 29 | Anti-cheat: autoclicker | `anticheat_autoclick` | off | **TUNED** | max_cps=20, alerts only |
| 30 | Events | `events` | off | **ON** | weekend events |
| 31 | King of the Hill | `koth` | off | **OFF** | events only |
| 32 | Reports | `reports` | on | **ON** | 60 s cooldown |
| 33 | IP bans | `ip_bans` | off | **ON** | for ban evaders; addresses stored as salted hashes |
| 34 | Block rollback | `block_rollback` | off | **ON** | needs Grief log (on) |
| 35 | Discord bridge | `discord_bridge` | off | **OFF** | turn on with your webhook URL |
| 36 | Log export | `log_export` | off | **ON** | for ban appeals |

### Plugins (SMP modes) (9)

| # | Feature | id | Default | **Loadout** | Settings / reason |
|---|---|---|---|---|---|
| 1 | Strength SMP | `strength` | off | **OFF** | second damage stack on top of Bliss; hits the cap constantly |
| 2 | Bliss SMP | `bliss` | off | **TUNED** | start_energy=5, gem cd 60 s, ultimate cd 90 s, starter=true |
| 3 | Unstable SMP | `unstable` | off | **TUNED** | nuke_cd=0, stab_cd=0, dogs_cd=0, nuke_tnt=150, stab_tnt=64, dogs=20 · Null only from the Totem of Null |
| 4 | Glitch SMP | `glitch` | off | **OFF** | event weekends only (minutes=10) |
| 5 | Infuse SMP | `infuse` | off | **OFF** | duplicates Bliss gems (carried-item perks); pick one |
| 6 | Lifesteal SMP | `lifesteal` | off | **TUNED** | start=10, max=15, elimination=spectator, natural=false, recipe=true |
| 7 | Ranked SMP | `ranked` | off | **TUNED** | k=24, tab=true, bans END_CRYSTAL,RESPAWN_ANCHOR |
| 8 | Trim SMP | `trim` | off | **ON** | full_set=true |
| 9 | Level SMP | `level` | off | **OFF** | its bonus hearts are ignored while Lifesteal owns hearts |

### Kits (3)

| # | Feature | id | Default | **Loadout** | Settings / reason |
|---|---|---|---|---|---|
| 1 | Kits | `kits` | on | **ON** | allowed=pvp_* · 10 min cooldown, not in combat |
| 2 | Respawn kit | `respawn_kit` | off | **OFF** | would undo the cost of dying in Lifesteal |
| 3 | Bot kits | `bot_kits` | off | **ON** | bots wear PvP kits from KIts.zip |

### Bosses (3)

| # | Feature | id | Default | **Loadout** | Settings / reason |
|---|---|---|---|---|---|
| 1 | Wither King | `boss_wither_king` | off | **OFF** | events only |
| 2 | Warden Overlord | `boss_warden` | off | **OFF** | events only |
| 3 | Null Titan | `boss_null_titan` | off | **OFF** | events only (Unstable finale) |
---

## 4. Bot / Army / World Edit Ops Plan

**CPU budget for a 2-core host** (scale linearly with cores). The main thread has 50 ms per tick:

| Consumer | Budget | How it's enforced |
|---|---|---|
| World Edit + schematics | ≤30 ms/tick (shared by every edit) | Hard cap in `EditQueue`; work stops 2 ms early. CI measured a 28.0 ms peak. |
| Bot AI | 4 ms/tick (`budget_ms`) | Round-robin; bots far from players think 10× less often |
| Pregen | `parallel=4` async chunk loads | Loads are async; the main thread only finishes them |
| Mobs | `mob_cap per_chunk=40` | Spawns are cancelled above the cap |

**Rule: never run World Edit, pregen and an army at the same time during peak hours.** Edits have the highest priority; armies are refused above `mspt_limit=35`.

**Bots:**
* `/bot spawn <stacked|archer|mace|spear|slayer|null|clown> <easy|normal|hard> [name]` spawns one bot. Hard bots strafe, jump-crit, chase pearls, eat gapples, pop totems and raise a shield when you swing (an axe disables it).
* Practice arena: build a fenced area near spawn and spawn bots there. Bots are temporary; they vanish when their chunk unloads or on restart.
* `/bot list` shows the count, AI ms per tick and teams. `/bot remove all` is the panic button.

**Armies (events):**
* `/bot army <count> <mixed|archetype> <tier> <team>` spawns an army.
* The size is clamped by: `army_cap`, the global `max_bots`, cores × 15, free memory ÷ 24 MB, and the current MSPT.
* Bots spawn 4 per tick, in a grid formation, and follow the caller.
* `/bot walk [x z]` marches them; `/bot stay` holds; `/bot follow` regroups.
* Budget: **24 bots** total on 2 cores, about 1–1.5 ms AI per tick in CI with 5 hard bots.

**Unstable extras:**
* `/homebase unstable trader` spawns the Trader at an event hub. Strikes cost 1 nether star + 16 emerald blocks.
* A Totem of Null brings 15 Null and a Null Horn. Null only comes from a **Totem of Null** (`/homebase give unstable_totem_of_null`, or the kit totems named "Totem of Null" in KIts.zip). Carrying one summons Null as your guard (a VexBot bot when VexBot is installed). Each totem works once; when it pops, Null "fell out of the world" and is gone.
* Orbital strike rods are plain fishing rods (no enchantment glint). The nuke releases every TNT in the same tick, at the same height, with the same 80-tick fuse, laid out in up to 10 Wemmbu-style rings (radii 6, 11 … 51), so the whole strike goes off at once. The stab drops a TNT column (one every 2 blocks, 1-tick fuse) and stops at bedrock-hard blocks.
* `/homebase nulltitan spawn` (Bosses › Null Titan) is the Unstable finale boss.
* Kingdoms aren't a separate feature. Use the Trust list plus team names on army bots.

**World Edit SOP (admins only):**
1. Get the wand with `//wand` (wooden axe): left-click sets pos1, right-click sets pos2.
2. Edit with any of these:
   * `//set 70%stone,30%andesite`
   * `//replace dirt grass_block`
   * `//copy` then `//paste`
   * `//sphere|hsphere|cyl|hcyl|pyramid|hpyramid <pattern> <size> [h]`
   * `//brush sphere stone 4` (bound to the held item, 200-block range)
3. `//undo` keeps 10 steps per player.
4. The limit is 1,000,000 blocks per edit and 3,000,000 per schematic paste.

**Null Capital:**
1. Stand at the corner where it should go: `/schem load null_capital`, then `/schem paste`.
2. It's about 1.74 M blocks, at roughly 12k blocks per tick → about 2–3 minutes at 30 ms/tick. TPS stays ≥18.
3. Paste it into `homebase_null` (`/homebase worlds go null`) or a far-away flat area first.
4. Signs and chests come out empty.
5. `//undo` removes the whole paste.

Your own `.litematic` files go in `plugins/Homebase/schematics/`.

---

## 5. Player Experience & Governance Pack

**MOTD** (Players › MOTD):
* `line1`: `<gradient:#a855f7:#6366f1><bold>Homebase SMP</bold></gradient> <gray>· Season 1`
* `line2`: `<gray>Lifesteal · Bliss · Unstable · <white>/kit rules`

**Join message:** `<green>+</green> <gray><player></gray> <dark_gray>·</dark_gray> <gray>read <white>/kit rules</white> before you fight`

**Quit message:** `<red>-</red> <gray><player></gray>`

**Tab:**
* header: `<light_purple><bold>Homebase SMP</bold></light_purple>`
* footer: `<gray>TPS <white><tps></white> · <white><online></white> online · /kit rules`

**Announcements** (every 15 min, `|`-separated): `<light_purple>New here? Read /kit rules|<gray>Combat logging kills you. Stay 20 seconds after a fight.|<gray>Hearts can be withdrawn with /withdraw|<gray>Report bugs to staff, never abuse them.`

**`/kit rules`** (player-facing; set the `rules` list in config.yml):
1. Be respectful in chat. No slurs, threats or doxxing.
2. No cheats, x-ray, duping or exploits. Report bugs to staff.
3. No griefing or stealing from bases that trust you. Raiding enemy bases is allowed.
4. Combat logging kills you. Wait 20 seconds after taking damage.
5. One account per person. Alts used to farm hearts or energy get banned.
6. Staff decisions are final. Appeal politely in the appeal channel.

**Ban disclosures** (shown automatically on the player Bans pages, in plain words):
* **Banned on this server:** Bedrock, Barrier, Command block (server list) · Enchanted golden apples · TNT minecarts.
* **Banned in Lifesteal SMP:** Enchanted golden apple.
* **Banned in Ranked SMP:** End crystal, Respawn anchor.
* **Limits:**
  * Protection III, Sharpness IV, Power IV
  * one mace on the whole server
  * no strong Strength, Harming or Turtle Master potions
  * at most 2 totems, with a 10 s cooldown between them
  * 10 s golden-apple cooldown
  * 3 s pearl cooldown
  * no elytra while in combat

**Staff SOPs:**

| Situation | Steps |
|---|---|
| Hacking report | `/vanish` → `/staffmode` → watch → `/freeze <p>` for a screenshare if needed → `/hban <p> 7d Cheating (fly)` → `/history <p>` |
| X-ray alert | Check `/homebase grief` near their mining area → `/invsee <p>` → first offence `/hwarn`; repeat offence `/hban <p> 3d X-ray` |
| Grief claim | `/homebase grief` at the spot (last 200k block changes, radius 8) → restore by hand or with World Edit → `/hban` for 1–7 d |
| Chat abuse | `/hmute <p> 1h <reason>`; 3 warnings auto-ban for 1 d (`warnings.auto_ban_at=3`) |
| Heart farming / alts | Alt alerts flag shared address hashes → compare play patterns → ban the alt, `/homebase hearts <main> <n>` to undo the farmed hearts |
| Lag | `/homebase lag` (TPS, MSPT, edits, bots, entities per world) → `/bot remove all` → pause World Edit → `minecraft:kill @e[type=item]` |
| Elimination appeal | Revive with `/homebase hearts <p> 3` (also takes them out of spectator) |

---

## 6. Local Deployment & Rollback Checklist

**Before installing:**
- [ ] Paper **1.21.11 or newer** (or a Paper fork), **Java 21**. Players need a 1.21.6+ client for dialogs.
- [ ] Stop the server and back up `world/`, `world_nether/`, `world_the_end/` and `plugins/`.
- [ ] Download `Homebase-1.0.0.jar` from the release and check it against `SHA256SUMS.txt` (`sha256sum -c`).
- [ ] Remove any old `homebase-0.x.jar`. 1.0.0 is a different plugin and doesn't read 0.x data.

**Install:**
1. Copy the JAR to `plugins/`, start the server, and confirm the log shows `HOMEBASE_NATIVE_DIALOG_API_OK` and `Homebase 1.0.0 enabled`.
2. Run `/homebase selftest` from the console on the **empty** server. Expect `HOMEBASE_SELFTEST_DONE pass=15 fail=0`. With players online it skips maintenance, border and gamerule switching.
3. Open `/homebase` and apply Section 3. Then turn on the modes: Plugins → Lifesteal, Bliss, Unstable, Ranked, Trim. Then set the Stacking rules from Section 2.
4. Pregen: `/homebase pregen world 190` (do it before opening, off-peak).
5. Run `/homebase backup` once with Backups set to `worlds=true`.
6. Give `homebase.staff` to moderators. Keep `homebase.admin` to owners only. Grant `homebase.exempt` sparingly (it bypasses bans).

**Daily:**
* Backups run every 6 h and keep 8. Check `/homebase lag` at peak.

**Rollback:**

| Problem | Fix |
|---|---|
| Bad setting | `/homebase rollback` → pick a snapshot → `/homebase rollback <#>` (instant, no restart) |
| Feature misbehaves | Switch it OFF in the panel. It unregisters right away. |
| Bad World Edit | `//undo` (10 steps per player) |
| Broken world | Stop the server → restore the world from `plugins/Homebase/backups/homebase-*.zip` or your own backup → start |
| Remove Homebase completely | Stop → delete the JAR (and `plugins/Homebase/` if you want no data left) → start. Nothing in vanilla data depends on it. Note that max-health modifiers are removed when the plugin stops. |

**Multiple servers:** there's no licence or server-count limit. Copy `plugins/Homebase/config.yml` to clone a loadout. `data.yml` belongs to each server.
