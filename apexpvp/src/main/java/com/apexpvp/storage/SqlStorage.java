package com.apexpvp.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Shared JDBC implementation; subclasses provide the pool settings and SQL dialect differences. */
public abstract class SqlStorage implements StorageProvider {
    protected final Logger log;
    protected HikariDataSource ds;
    private final ExecutorService executor;
    private final int defaultElo;

    protected SqlStorage(Logger log, int threads, int defaultElo) {
        this.log = log;
        this.defaultElo = defaultElo;
        ThreadFactory tf = new ThreadFactory() {
            private int n;
            @Override public synchronized Thread newThread(Runnable r) {
                Thread t = new Thread(r, "ApexPvP-DB-" + (++n));
                t.setDaemon(true);
                return t;
            }
        };
        executor = Executors.newFixedThreadPool(threads, tf);
    }

    protected abstract HikariConfig config();

    protected abstract List<String> schema();

    /** Upsert a full players row. */
    protected abstract String upsertPlayer();

    protected abstract String upsertRating();

    protected abstract String upsertLayout();

    @Override
    public void init() throws Exception {
        HikariConfig cfg = config();
        cfg.setPoolName("ApexPvP-" + name());
        ds = new HikariDataSource(cfg);
        try (Connection c = ds.getConnection(); Statement st = c.createStatement()) {
            for (String sql : schema()) st.execute(sql);
        }
    }

    protected <T> CompletableFuture<T> async(Callable<T> task) {
        CompletableFuture<T> f = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try { f.complete(task.call()); }
                catch (Throwable t) {
                    log.log(Level.WARNING, "Database task failed", t);
                    f.completeExceptionally(t);
                }
            });
        } catch (RejectedExecutionException e) {
            f.completeExceptionally(e);
        }
        return f;
    }

    @Override
    public ProfileData loadProfileBlocking(UUID uuid, String name) throws SQLException {
        try (Connection c = ds.getConnection()) {
            ProfileData p = read(c, uuid);
            if (p == null) p = new ProfileData(uuid, name);
            p.name = name;
            p.lastSeen = System.currentTimeMillis();
            try (PreparedStatement ps = c.prepareStatement("SELECT kit_id, preset, data FROM kit_layouts WHERE uuid=?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) p.layouts.put(rs.getString(1) + ":" + rs.getInt(2), rs.getString(3));
                }
            }
            return p;
        }
    }

    private ProfileData read(Connection c, UUID uuid) throws SQLException {
        ProfileData p = null;
        try (PreparedStatement ps = c.prepareStatement("SELECT name, kills, deaths, wins, losses, matches, streak, best_streak, first_join, last_seen, settings FROM apex_players WHERE uuid=?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    p = new ProfileData(uuid, rs.getString(1));
                    p.kills = rs.getInt(2); p.deaths = rs.getInt(3); p.wins = rs.getInt(4); p.losses = rs.getInt(5); p.matches = rs.getInt(6);
                    p.streak = rs.getInt(7); p.bestStreak = rs.getInt(8); p.firstJoin = rs.getLong(9); p.lastSeen = rs.getLong(10);
                    String s = rs.getString(11);
                    p.settingsRaw = s == null ? "" : s;
                }
            }
        }
        if (p == null) return null;
        try (PreparedStatement ps = c.prepareStatement("SELECT kit_id, elo, games, wins, losses, shield, peak, last_played, last_decay FROM apex_ratings WHERE uuid=?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    KitRating r = new KitRating(rs.getString(1), rs.getInt(2));
                    r.games = rs.getInt(3); r.wins = rs.getInt(4); r.losses = rs.getInt(5); r.shield = rs.getInt(6); r.peak = rs.getInt(7);
                    r.lastPlayed = rs.getLong(8); r.lastDecay = rs.getLong(9);
                    p.ratings.put(r.kitId, r);
                }
            }
        }
        return p;
    }

    @Override
    public CompletableFuture<ProfileData> loadProfile(UUID uuid) {
        return async(() -> { try (Connection c = ds.getConnection()) { return read(c, uuid); } });
    }

    @Override
    public CompletableFuture<Optional<UUID>> findUuid(String name) {
        return async(() -> {
            try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement("SELECT uuid FROM apex_players WHERE LOWER(name)=LOWER(?) ORDER BY last_seen DESC")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) { return rs.next() ? Optional.of(UUID.fromString(rs.getString(1))) : Optional.empty(); }
            }
        });
    }

    private void writeProfile(Connection c, ProfileData p) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(upsertPlayer())) {
            ps.setString(1, p.uuid.toString()); ps.setString(2, p.name);
            ps.setInt(3, p.kills); ps.setInt(4, p.deaths); ps.setInt(5, p.wins); ps.setInt(6, p.losses); ps.setInt(7, p.matches);
            ps.setInt(8, p.streak); ps.setInt(9, p.bestStreak); ps.setLong(10, p.firstJoin); ps.setLong(11, p.lastSeen); ps.setString(12, p.settingsRaw);
            ps.executeUpdate();
        }
        if (p.ratings.isEmpty()) return;
        try (PreparedStatement ps = c.prepareStatement(upsertRating())) {
            for (KitRating r : p.ratings.values()) {
                ps.setString(1, p.uuid.toString()); ps.setString(2, r.kitId); ps.setInt(3, r.elo); ps.setInt(4, r.games); ps.setInt(5, r.wins);
                ps.setInt(6, r.losses); ps.setInt(7, r.shield); ps.setInt(8, r.peak); ps.setLong(9, r.lastPlayed); ps.setLong(10, r.lastDecay);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    @Override
    public CompletableFuture<Void> saveProfile(ProfileData snapshot) {
        return async(() -> {
            try (Connection c = ds.getConnection()) {
                c.setAutoCommit(false);
                try { writeProfile(c, snapshot); c.commit(); }
                catch (SQLException e) { c.rollback(); throw e; }
                finally { c.setAutoCommit(true); }
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<Void> saveMatch(MatchRecord r) {
        return async(() -> {
            try (Connection c = ds.getConnection()) {
                c.setAutoCommit(false);
                try {
                    try (PreparedStatement ps = c.prepareStatement("INSERT INTO apex_matches (kit_id, ranked, format, winners, losers, score, elo_change, duration_ms, ended_at) VALUES (?,?,?,?,?,?,?,?,?)")) {
                        ps.setString(1, r.kitId()); ps.setInt(2, r.ranked() ? 1 : 0); ps.setString(3, r.format());
                        ps.setString(4, String.join(",", r.winners())); ps.setString(5, String.join(",", r.losers())); ps.setString(6, r.score());
                        ps.setInt(7, r.eloChange()); ps.setLong(8, r.durationMillis()); ps.setLong(9, r.endedAt());
                        ps.executeUpdate();
                    }
                    for (ProfileData p : r.profiles()) writeProfile(c, p);
                    c.commit();
                } catch (SQLException e) { c.rollback(); throw e; }
                finally { c.setAutoCommit(true); }
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<Void> saveLayout(UUID uuid, String kitId, int preset, String data) {
        return async(() -> {
            try (Connection c = ds.getConnection()) {
                if (data == null) {
                    try (PreparedStatement ps = c.prepareStatement("DELETE FROM kit_layouts WHERE uuid=? AND kit_id=? AND preset=?")) {
                        ps.setString(1, uuid.toString()); ps.setString(2, kitId); ps.setInt(3, preset); ps.executeUpdate();
                    }
                } else {
                    try (PreparedStatement ps = c.prepareStatement(upsertLayout())) {
                        ps.setString(1, uuid.toString()); ps.setString(2, kitId); ps.setInt(3, preset); ps.setString(4, data); ps.setLong(5, System.currentTimeMillis());
                        ps.executeUpdate();
                    }
                }
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<List<LeaderboardEntry>> topRatings(String kitId, int limit) {
        return async(() -> {
            List<LeaderboardEntry> out = new ArrayList<>();
            try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(
                "SELECT r.uuid, p.name, r.elo, r.wins, r.losses FROM apex_ratings r JOIN apex_players p ON p.uuid=r.uuid WHERE r.kit_id=? AND r.games>0 ORDER BY r.elo DESC, r.wins DESC LIMIT ?")) {
                ps.setString(1, kitId); ps.setInt(2, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(new LeaderboardEntry(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)));
                }
            }
            return out;
        });
    }

    @Override
    public CompletableFuture<List<LeaderboardEntry>> topWins(int limit) {
        return async(() -> {
            List<LeaderboardEntry> out = new ArrayList<>();
            try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(
                "SELECT uuid, name, wins, wins, losses FROM apex_players WHERE matches>0 ORDER BY wins DESC, kills DESC LIMIT ?")) {
                ps.setInt(1, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(new LeaderboardEntry(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)));
                }
            }
            return out;
        });
    }

    @Override
    public CompletableFuture<Integer> rankPosition(String kitId, int elo) {
        return async(() -> {
            try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM apex_ratings WHERE kit_id=? AND games>0 AND elo>?")) {
                ps.setString(1, kitId); ps.setInt(2, elo);
                try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) + 1 : 1; }
            }
        });
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) log.warning("Database executor did not finish within 10s; pending writes may be lost");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (ds != null) ds.close();
    }

    protected int defaultElo() { return defaultElo; }
}
