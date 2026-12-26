package com.apexpvp.storage;

import com.zaxxer.hikari.HikariConfig;
import java.util.List;
import java.util.logging.Logger;

/** MySQL 8 / MariaDB 10.5+ through Paper's bundled MySQL Connector/J (it speaks to both). */
public final class MySqlStorage extends SqlStorage {
    private final String host, database, user, password, flavour;
    private final int port, poolSize;
    private final boolean ssl;

    public MySqlStorage(Logger log, String flavour, String host, int port, String database, String user, String password, boolean ssl, int poolSize, int threads, int defaultElo) {
        super(log, threads, defaultElo);
        this.flavour = flavour; this.host = host; this.port = port; this.database = database; this.user = user; this.password = password;
        this.ssl = ssl; this.poolSize = poolSize;
    }

    @Override public String name() { return flavour; }

    @Override
    protected HikariConfig config() {
        HikariConfig c = new HikariConfig();
        c.setDriverClassName("com.mysql.cj.jdbc.Driver");
        c.setJdbcUrl("jdbc:mysql://" + host + ":" + port + "/" + database + "?useSSL=" + ssl + "&allowPublicKeyRetrieval=" + !ssl
            + "&characterEncoding=utf8&useUnicode=true&rewriteBatchedStatements=true");
        c.setUsername(user);
        c.setPassword(password);
        c.setMaximumPoolSize(poolSize);
        c.setMinimumIdle(Math.min(2, poolSize));
        c.setConnectionTimeout(10_000);
        c.setMaxLifetime(1_500_000);
        c.setKeepaliveTime(300_000);
        c.addDataSourceProperty("cachePrepStmts", "true");
        c.addDataSourceProperty("prepStmtCacheSize", "250");
        c.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        return c;
    }

    @Override
    protected List<String> schema() {
        return List.of(
            "CREATE TABLE IF NOT EXISTS apex_players (uuid VARCHAR(36) PRIMARY KEY, name VARCHAR(16) NOT NULL, kills INT NOT NULL DEFAULT 0, deaths INT NOT NULL DEFAULT 0, wins INT NOT NULL DEFAULT 0, losses INT NOT NULL DEFAULT 0, matches INT NOT NULL DEFAULT 0, streak INT NOT NULL DEFAULT 0, best_streak INT NOT NULL DEFAULT 0, first_join BIGINT NOT NULL DEFAULT 0, last_seen BIGINT NOT NULL DEFAULT 0, settings TEXT, INDEX idx_apex_players_name (name)) DEFAULT CHARSET=utf8mb4",
            "CREATE TABLE IF NOT EXISTS apex_ratings (uuid VARCHAR(36) NOT NULL, kit_id VARCHAR(32) NOT NULL, elo INT NOT NULL, games INT NOT NULL DEFAULT 0, wins INT NOT NULL DEFAULT 0, losses INT NOT NULL DEFAULT 0, shield INT NOT NULL DEFAULT 0, peak INT NOT NULL DEFAULT 0, last_played BIGINT NOT NULL DEFAULT 0, last_decay BIGINT NOT NULL DEFAULT 0, PRIMARY KEY (uuid, kit_id), INDEX idx_apex_ratings_kit_elo (kit_id, elo)) DEFAULT CHARSET=utf8mb4",
            "CREATE TABLE IF NOT EXISTS apex_matches (id BIGINT AUTO_INCREMENT PRIMARY KEY, kit_id VARCHAR(32) NOT NULL, ranked INT NOT NULL, format VARCHAR(8) NOT NULL, winners TEXT, losers TEXT, score VARCHAR(16), elo_change INT, duration_ms BIGINT, ended_at BIGINT) DEFAULT CHARSET=utf8mb4",
            "CREATE TABLE IF NOT EXISTS kit_layouts (uuid VARCHAR(36) NOT NULL, kit_id VARCHAR(32) NOT NULL, preset INT NOT NULL DEFAULT 0, data MEDIUMTEXT NOT NULL, updated BIGINT NOT NULL DEFAULT 0, PRIMARY KEY (uuid, kit_id, preset)) DEFAULT CHARSET=utf8mb4");
    }

    @Override
    protected String upsertPlayer() {
        return "INSERT INTO apex_players (uuid, name, kills, deaths, wins, losses, matches, streak, best_streak, first_join, last_seen, settings) VALUES (?,?,?,?,?,?,?,?,?,?,?,?) "
            + "ON DUPLICATE KEY UPDATE name=VALUES(name), kills=VALUES(kills), deaths=VALUES(deaths), wins=VALUES(wins), losses=VALUES(losses), matches=VALUES(matches), streak=VALUES(streak), best_streak=VALUES(best_streak), last_seen=VALUES(last_seen), settings=VALUES(settings)";
    }

    @Override
    protected String upsertRating() {
        return "INSERT INTO apex_ratings (uuid, kit_id, elo, games, wins, losses, shield, peak, last_played, last_decay) VALUES (?,?,?,?,?,?,?,?,?,?) "
            + "ON DUPLICATE KEY UPDATE elo=VALUES(elo), games=VALUES(games), wins=VALUES(wins), losses=VALUES(losses), shield=VALUES(shield), peak=VALUES(peak), last_played=VALUES(last_played), last_decay=VALUES(last_decay)";
    }

    @Override
    protected String upsertLayout() {
        return "INSERT INTO kit_layouts (uuid, kit_id, preset, data, updated) VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE data=VALUES(data), updated=VALUES(updated)";
    }
}
