# DonutSMP-Core

A complete, production-ready SMP economy & competition core for Paper/Folia **1.21.4+** (Java 21),
built **dialogue-first**: every shop, marketplace, duel, team and settings screen uses the native
Paper Dialog API — no 54-slot chest GUIs. Bedrock (Geyser/Floodgate) clients automatically get a
chat-link fallback to the same commands.

## Features

- **Dual currency** — money (`/bal`, `/pay` with a >25%-of-balance confirmation, `/baltop`) and
  **shards** (1 per 10 min of active play — standing still counts as AFK — plus duel/streak bonuses).
- **Server shop** (`/shop`) — categories, quantity dialogue (1–2304, ×1/×16/×64/fill), live totals.
- **Sell** (`/sell`, `/sellall`, `/worth`) — per-material toggles, configurable multiplier, team sell
  bonus, Sell Wand bonus; filled shulker boxes are always protected.
- **Auction House** (`/ah`) — search/filter/sort, Buy-It-Now and timed auctions with escrowed bids,
  2% listing fee, shulker-contents inspection, expiry sweep into the seller's Claim Vault.
- **Buy orders** (`/order`) — full escrow up-front, highest-paying first, partial fills, expiry refunds.
- **Claim Vault** (`/claim`) — anything that can't fit in an inventory (shop overflow, deliveries,
  expired listings, duel-crash recovery) lands here instead of being lost.
- **PvP** — 15s combat tag (action-bar countdown) blocking escapes, kill attribution for melee,
  projectiles, TNT minecarts, beds, anchors and player-placed end crystals, K/D, killstreaks and
  **bounties** (`/bounty`) with escrowed placements and claim broadcasts.
- **Duels** (`/duel`) — own-loot keep-inventory, own-loot risk-loot (loser forfeits everything),
  crystal / netherite-pot / elytra-mace kits; disposable arena slots with snapshot rollback,
  inventory snapshot persistence + crash recovery, escrowed wagers and ELO.
- **Teams** (`/team`) — OWNER/OFFICER/MEMBER roles, invites, public browse, shared bank, shared
  home, allies, friendly-fire toggle, team chat (`#` toggle in the team dialogue), member sell bonus.
- **Homes & teleports** — `/home` dialogue with rank-based limits, `/tpa`/`/tpahere` with warmup,
  `/spawn`, `/rtp` dimension dialogue with safe-location search.
- **Leaderboards & profiles** (`/leaderboards`, `/profile`) — balance, kills, shards, ELO, deaths,
  crystal kills, playtime; profile actions (duel/pay/teleport) inline.
- **Admin** — `/eco` dialogue + commands, `/audit` ledger browser, `/donutsmp freeze|vanish|reload|info`,
  dupe-alert monitor. **Every** money/shard mutation writes an immutable `economy_ledger` row.

## Economy safety model

- All mutations run in a single DB transaction (`BEGIN` → conditional update / row lock → ledger
  insert → `COMMIT`) guarded by a per-player mutex; transfers lock both accounts in UUID order.
- Dialogue buttons carry single-use, expiring action tokens — double-clicks and stale dialogs are
  rejected instead of double-charging.
- Bids, wagers, bounties and buy orders escrow funds up-front; any failure path refunds exactly once.
- Items that don't fit go to the Claim Vault, never the void.

## Storage

SQLite by default (WAL, serialized writer pool). PostgreSQL or MySQL via HikariCP by editing
`config.yml` (`database.type`). Schema migrations live in `db/V1__initial_schema.sql` (9 indexes,
ledger append-only). Optional Redis pub/sub (`database.redis.enabled`) broadcasts economy/duel events
on `donutsmp:events` for external listeners (bungee glue, Discord bridges…).

## Placeholders (PlaceholderAPI)

`%donutsmp_balance%` · `%donutsmp_balance_formatted%` · `%donutsmp_balance_full%` · `%donutsmp_shards%` ·
`%donutsmp_kills%` · `%donutsmp_deaths%` · `%donutsmp_killstreak%` · `%donutsmp_best_killstreak%` ·
`%donutsmp_crystal_kills%` · `%donutsmp_elo%` · `%donutsmp_kd%` · `%donutsmp_team%` ·
`%donutsmp_combat_timer%` · `%donutsmp_combat%`

Soft-depend integrations: PlaceholderAPI, Vault (present for other plugins; DonutSMP-Core keeps its
own ledger as source of truth), Floodgate/Geyser-Spigot (Bedrock detection).

## Permissions

| Permission | Default | Grants |
| --- | --- | --- |
| `donutsmp.admin` | op | `/eco`, `/audit`, `/donutsmp` admin suite |
| `donutsmp.eco` | op | `/eco`, `/audit` |
| `donutsmp.homes.5` | false | 5 homes |
| `donutsmp.homes.10` | false | 10 homes |

## Build

```bash
./gradlew build        # tests + shadow jar → build/libs/DonutSMP-Core-1.0.0.jar
```

Requires Java 21. The jar is self-contained (HikariCP + PostgreSQL driver shaded; SQLite/MySQL
drivers are provided by Paper at runtime).

## Layout

```
net.donutsmp.core
├── DonutSMPCore            entry point, command wiring, Folia-safe scheduling hops
├── config/                 Messages (palette/format/parse), CoreConfig, Catalog (shop.yml)
├── database/               Hikari pools + tx helper, RedisBridge (raw RESP pub/sub)
├── dialogue/               Dialogs builders + DialogueManager (tokens, Bedrock fallback)
├── economy/                EconomyService (ledger, shards, /pay), ClaimService (vault)
├── shop/                   ShopService, ShardShopService
├── ah/  orders/            AuctionService, OrderService (escrowed marketplaces)
├── pvp/ duels/ teams/      CombatService+bounties, DuelService, TeamService
├── homes/ stats/ admin/    HomeService, LeaderboardService, AdminService
└── DonutPlaceholders       PlaceholderAPI expansion
```

MiniMessage palette: money `#2ECC71`, shards `#9B59B6`/`#00E5FF`, accents `#FF6B9D`, gray `#BDC3C7`, red `#E74C3C`.
