-- DonutSMP-Core V1 initial schema (SQLite dialect; Database.java translates identity columns for MySQL/PostgreSQL)
CREATE TABLE IF NOT EXISTS players (
  uuid TEXT PRIMARY KEY,
  username TEXT NOT NULL,
  balance BIGINT NOT NULL DEFAULT 0,
  shards BIGINT NOT NULL DEFAULT 0,
  kills INTEGER NOT NULL DEFAULT 0,
  deaths INTEGER NOT NULL DEFAULT 0,
  killstreak INTEGER NOT NULL DEFAULT 0,
  best_killstreak INTEGER NOT NULL DEFAULT 0,
  crystal_kills INTEGER NOT NULL DEFAULT 0,
  duel_elo INTEGER NOT NULL DEFAULT 1000,
  playtime_seconds BIGINT NOT NULL DEFAULT 0,
  combat_tags_logged INTEGER NOT NULL DEFAULT 0,
  settings_json TEXT,
  first_join BIGINT NOT NULL DEFAULT 0,
  last_seen BIGINT NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS economy_ledger (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  uuid TEXT NOT NULL,
  currency TEXT NOT NULL,
  delta BIGINT NOT NULL,
  balance_after BIGINT NOT NULL,
  reason TEXT NOT NULL,
  ref_id TEXT,
  created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS auction_listings (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  seller_uuid TEXT NOT NULL,
  seller_name TEXT NOT NULL,
  item_base64 TEXT NOT NULL,
  material TEXT NOT NULL,
  category TEXT NOT NULL,
  price BIGINT NOT NULL,
  is_bid BOOLEAN NOT NULL DEFAULT 0,
  highest_bid BIGINT NOT NULL DEFAULT 0,
  highest_bidder_uuid TEXT,
  expires_at BIGINT NOT NULL,
  status TEXT NOT NULL DEFAULT 'active',
  created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS buy_orders (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  creator_uuid TEXT NOT NULL,
  creator_name TEXT NOT NULL,
  material TEXT NOT NULL,
  item_signature TEXT NOT NULL,
  qty_total BIGINT NOT NULL,
  qty_filled BIGINT NOT NULL DEFAULT 0,
  unit_price BIGINT NOT NULL,
  escrow_remaining BIGINT NOT NULL,
  expires_at BIGINT NOT NULL,
  status TEXT NOT NULL DEFAULT 'active',
  created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS claim_vault (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  owner_uuid TEXT NOT NULL,
  source_type TEXT NOT NULL,
  item_base64 TEXT NOT NULL,
  amount BIGINT NOT NULL DEFAULT 1,
  created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS bounties (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  target_uuid TEXT NOT NULL,
  target_name TEXT NOT NULL,
  placer_uuid TEXT NOT NULL,
  placer_name TEXT NOT NULL,
  amount BIGINT NOT NULL,
  message TEXT,
  anonymous BOOLEAN NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'active',
  created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS homes (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  owner_uuid TEXT NOT NULL,
  name TEXT NOT NULL,
  world TEXT NOT NULL,
  x DOUBLE NOT NULL,
  y DOUBLE NOT NULL,
  z DOUBLE NOT NULL,
  yaw REAL NOT NULL DEFAULT 0,
  pitch REAL NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS teams (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL UNIQUE,
  tag TEXT,
  owner_uuid TEXT NOT NULL,
  bank_balance BIGINT NOT NULL DEFAULT 0,
  friendly_fire BOOLEAN NOT NULL DEFAULT 0,
  home_world TEXT,
  home_x DOUBLE,
  home_y DOUBLE,
  home_z DOUBLE,
  home_yaw REAL NOT NULL DEFAULT 0,
  home_pitch REAL NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS team_members (
  team_id BIGINT NOT NULL,
  player_uuid TEXT NOT NULL,
  role TEXT NOT NULL DEFAULT 'MEMBER',
  joined_at BIGINT NOT NULL,
  PRIMARY KEY (team_id, player_uuid)
);
CREATE TABLE IF NOT EXISTS team_allies (
  team_id BIGINT NOT NULL,
  ally_team_id BIGINT NOT NULL,
  PRIMARY KEY (team_id, ally_team_id)
);
CREATE TABLE IF NOT EXISTS duel_history (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  player_a TEXT NOT NULL,
  player_b TEXT NOT NULL,
  winner TEXT NOT NULL,
  mode TEXT NOT NULL,
  wager BIGINT NOT NULL DEFAULT 0,
  risk_loot BOOLEAN NOT NULL DEFAULT 0,
  duration_seconds BIGINT NOT NULL,
  created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS active_duels (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  player_a TEXT NOT NULL,
  player_b TEXT NOT NULL,
  mode TEXT NOT NULL,
  wager BIGINT NOT NULL DEFAULT 0,
  snapshot_a TEXT,
  snapshot_b TEXT,
  created_at BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_ledger_uuid_time ON economy_ledger (uuid, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_ah_status_expires ON auction_listings (status, expires_at);
CREATE INDEX IF NOT EXISTS idx_ah_material_status ON auction_listings (material, status);
CREATE INDEX IF NOT EXISTS idx_ah_seller_status ON auction_listings (seller_uuid, status);
CREATE INDEX IF NOT EXISTS idx_orders_status_price ON buy_orders (status, unit_price DESC);
CREATE INDEX IF NOT EXISTS idx_orders_creator_status ON buy_orders (creator_uuid, status);
CREATE INDEX IF NOT EXISTS idx_claim_owner ON claim_vault (owner_uuid, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_bounties_target_status ON bounties (target_uuid, status);
CREATE INDEX IF NOT EXISTS idx_homes_owner ON homes (owner_uuid, name);
