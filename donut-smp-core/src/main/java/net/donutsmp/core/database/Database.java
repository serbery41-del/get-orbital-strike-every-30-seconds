package net.donutsmp.core.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.CoreConfig;

/**
 * HikariCP pool over SQLite (default, single-node), MySQL/MariaDB or PostgreSQL.
 * All economy writes go through {@link #tx} so balance + ledger commit together or not at all.
 * V1 schema ships as a resource and is translated for the identity-column dialect differences.
 */
public final class Database {
    public interface SqlWork<T> { T run(Connection c) throws SQLException; }

    private final DonutSMPCore plugin;
    private final Logger log;
    private final CoreConfig cfg;
    private HikariDataSource pool;

    public Database(DonutSMPCore plugin, CoreConfig cfg) {
        this.plugin = plugin;
        this.log = plugin.getLogger();
        this.cfg = cfg;
    }

    public void start() {
        HikariConfig hc = new HikariConfig();
        if (cfg.isSqlite()) {
            String path = new java.io.File(plugin.getDataFolder(), "donutsmp.db").getAbsolutePath().replace('\\', '/');
            hc.setJdbcUrl("jdbc:sqlite:" + path);
            hc.setDriverClassName("org.sqlite.JDBC");
            hc.setMaximumPoolSize(1); // SQLite is single-writer; the pool serializes instead of erroring with SQLITE_BUSY
            hc.setMinimumIdle(1);
        } else if (cfg.isPostgres()) {
            hc.setJdbcUrl("jdbc:postgresql://" + cfg.dbHost + ":" + cfg.dbPort + "/" + cfg.dbName);
            hc.setDriverClassName("org.postgresql.Driver");
            hc.setUsername(cfg.dbUser);
            hc.setPassword(cfg.dbPass);
            hc.setMaximumPoolSize(cfg.dbPoolSize);
        } else {
            hc.setJdbcUrl("jdbc:mysql://" + cfg.dbHost + ":" + cfg.dbPort + "/" + cfg.dbName
                + "?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true");
            hc.setDriverClassName("com.mysql.cj.jdbc.Driver");
            hc.setUsername(cfg.dbUser);
            hc.setPassword(cfg.dbPass);
            hc.setMaximumPoolSize(cfg.dbPoolSize);
        }
        hc.setPoolName("DonutSMP-Core");
        hc.setConnectionTestQuery("SELECT 1");
        pool = new HikariDataSource(hc);
        migrate();
        log.info("Database ready (" + cfg.dbType + ")");
    }

    public Connection get() throws SQLException {
        return pool.getConnection();
    }

    /** Runs work inside a single transaction: commit on success, rollback on any failure. */
    public <T> T tx(SqlWork<T> work) throws SQLException {
        try (Connection c = pool.getConnection()) {
            boolean previous = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                T result = work.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                try { c.rollback(); } catch (SQLException ignored) {}
                throw e;
            } finally {
                c.setAutoCommit(previous);
            }
        }
    }

    private void migrate() {
        String sql;
        try (InputStream in = plugin.getResource("db/V1__initial_schema.sql")) {
            if (in == null) throw new IllegalStateException("missing db/V1__initial_schema.sql");
            sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Could not read V1 schema", e);
        }
        if (cfg.isMysql()) sql = sql.replace("INTEGER PRIMARY KEY AUTOINCREMENT", "BIGINT PRIMARY KEY AUTO_INCREMENT");
        if (cfg.isPostgres()) sql = sql.replace("INTEGER PRIMARY KEY AUTOINCREMENT", "BIGSERIAL PRIMARY KEY");
        try (Connection c = pool.getConnection()) {
            if (cfg.isSqlite()) {
                try (Statement st = c.createStatement()) {
                    st.execute("PRAGMA journal_mode=WAL");
                    st.execute("PRAGMA synchronous=NORMAL");
                    st.execute("PRAGMA foreign_keys=ON");
                }
            }
            for (String stmt : sql.split(";")) {
                String s = stmt.trim();
                if (s.isEmpty() || s.startsWith("--")) continue;
                try (Statement st = c.createStatement()) {
                    st.execute(s);
                } catch (SQLException e) {
                    String msg = String.valueOf(e.getMessage()).toLowerCase();
                    if (msg.contains("exists") || msg.contains("duplicate")) continue; // idempotent re-run
                    log.log(Level.WARNING, "Schema statement failed: " + firstLine(s), e);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Schema migration failed", e);
        }
    }

    private static String firstLine(String s) {
        int nl = s.indexOf('\n');
        return nl < 0 ? s : s.substring(0, nl);
    }

    public void shutdown() {
        if (pool != null && !pool.isClosed()) pool.close();
    }

    public boolean isClosed() { return pool == null || pool.isClosed(); }
}
