package com.apexpvp.storage;

import com.zaxxer.hikari.HikariConfig;
import java.io.File;
import java.util.List;
import java.util.logging.Logger;

/** SQLite at plugins/ApexPvP/data.db (driver supplied by Paper). One connection, WAL journal. */
public final class SqliteStorage extends SqlStorage {
    private final File file;

    public SqliteStorage(Logger log, File file, int defaultElo) {
        super(log, 1, defaultElo);
        this.file = file;
    }

    @Override public String name() { return "SQLite"; }

    @Override
    protected HikariConfig config() {
        HikariConfig c = new HikariConfig();
        c.setDriverClassName("org.sqlite.JDBC");
        c.setJdbcUrl("jdbc:sqlite:" + file.getAbsolutePath());
        c.setMaximumPoolSize(1);
        c.setMinimumIdle(1);
        c.setConnectionTimeout(15_000);
        c.addDataSourceProperty("journal_mode", "WAL");
        c.addDataSourceProperty("synchronous", "NORMAL");
        c.addDataSourceProperty("busy_timeout", "5000");
        c.addDataSourceProperty("foreign_keys", "false");
        return c;
    }

    @Override
    protected List<String> schema() {
        return List.of(
            "CREATE TABLE IF NOT EXISTS apex_players (uuid VARCHAR(36) PRIMARY KEY, name VARCHAR(16) NOT NULL, kills INT NOT NULL DEFAULT 0, deaths INT NOT NULL DEFAULT 0, wins INT NOT NULL DEFAULT 0, losses INT NOT NULL DEFAULT 0, matches INT NOT NULL DEFAULT 0, streak INT NOT NULL DEFAULT 0, best_streak INT NOT NULL DEFAULT 0, first_join BIGINT NOT NULL DEFAULT 0, last_seen BIGINT NOT NULL DEFAULT 0, settings TEXT)",
            "CREATE TABLE IF NOT EXISTS apex_ratings (uuid VARCHAR(36) NOT NULL, kit_id VARCHAR(32) NOT NULL, elo INT NOT NULL, games INT NOT NULL DEFAULT 0, wins INT NOT NULL DEFAULT 0, losses INT NOT NULL DEFAULT 0, shield INT NOT NULL DEFAULT 0, peak INT NOT NULL DEFAULT 0, last_played BIGINT NOT NULL DEFAULT 0, last_decay BIGINT NOT NULL DEFAULT 0, PRIMARY KEY (uuid, kit_id))",
            "CREATE INDEX IF NOT EXISTS idx_apex_ratings_kit_elo ON apex_ratings (kit_id, elo)",
            "CREATE TABLE IF NOT EXISTS apex_matches (id INTEGER PRIMARY KEY AUTOINCREMENT, kit_id VARCHAR(32) NOT NULL, ranked INT NOT NULL, format VARCHAR(8) NOT NULL, winners TEXT, losers TEXT, score VARCHAR(16), elo_change INT, duration_ms BIGINT, ended_at BIGINT)",
            "CREATE TABLE IF NOT EXISTS kit_layouts (uuid VARCHAR(36) NOT NULL, kit_id VARCHAR(32) NOT NULL, preset INT NOT NULL DEFAULT 0, data TEXT NOT NULL, updated BIGINT NOT NULL DEFAULT 0, PRIMARY KEY (uuid, kit_id, preset))");
    }

    @Override
    protected String upsertPlayer() {
        return "INSERT INTO apex_players (uuid, name, kills, deaths, wins, losses, matches, streak, best_streak, first_join, last_seen, settings) VALUES (?,?,?,?,?,?,?,?,?,?,?,?) "
            + "ON CONFLICT(uuid) DO UPDATE SET name=excluded.name, kills=excluded.kills, deaths=excluded.deaths, wins=excluded.wins, losses=excluded.losses, matches=excluded.matches, streak=excluded.streak, best_streak=excluded.best_streak, last_seen=excluded.last_seen, settings=excluded.settings";
    }

    @Override
    protected String upsertRating() {
        return "INSERT INTO apex_ratings (uuid, kit_id, elo, games, wins, losses, shield, peak, last_played, last_decay) VALUES (?,?,?,?,?,?,?,?,?,?) "
            + "ON CONFLICT(uuid, kit_id) DO UPDATE SET elo=excluded.elo, games=excluded.games, wins=excluded.wins, losses=excluded.losses, shield=excluded.shield, peak=excluded.peak, last_played=excluded.last_played, last_decay=excluded.last_decay";
    }

    @Override
    protected String upsertLayout() {
        return "INSERT INTO kit_layouts (uuid, kit_id, preset, data, updated) VALUES (?,?,?,?,?) ON CONFLICT(uuid, kit_id, preset) DO UPDATE SET data=excluded.data, updated=excluded.updated";
    }
}
