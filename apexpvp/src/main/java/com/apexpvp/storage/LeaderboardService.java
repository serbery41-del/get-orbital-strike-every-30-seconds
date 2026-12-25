package com.apexpvp.storage;

import com.apexpvp.ApexPvP;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Caches leaderboard queries for {@code leaderboard.cache-seconds}; the database is only hit on a cache miss. */
public final class LeaderboardService {
    public static final String WINS = "#wins";
    private record Cached(List<LeaderboardEntry> rows, long at) {}

    private final ApexPvP plugin;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<List<LeaderboardEntry>>> inflight = new HashMap<>();

    public LeaderboardService(ApexPvP plugin) { this.plugin = plugin; }

    /** Completes on the main thread. */
    public CompletableFuture<List<LeaderboardEntry>> top(String key) {
        Cached c = cache.get(key);
        long ttl = plugin.cfg().leaderboardCacheSeconds * 1000L;
        if (c != null && System.currentTimeMillis() - c.at < ttl) return CompletableFuture.completedFuture(c.rows);
        CompletableFuture<List<LeaderboardEntry>> running = inflight.get(key);
        if (running != null) return running;
        int size = plugin.cfg().leaderboardSize;
        CompletableFuture<List<LeaderboardEntry>> db = WINS.equals(key) ? plugin.storage().topWins(size) : plugin.storage().topRatings(key, size);
        CompletableFuture<List<LeaderboardEntry>> out = new CompletableFuture<>();
        inflight.put(key, out);
        db.whenComplete((rows, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            inflight.remove(key);
            if (err != null) {
                plugin.getLogger().warning("Leaderboard query failed: " + err);
                out.complete(c == null ? List.of() : c.rows);
                return;
            }
            cache.put(key, new Cached(rows, System.currentTimeMillis()));
            out.complete(rows);
        }));
        return out;
    }

    /** Cached rows only (never queries); used by placeholders. */
    public List<LeaderboardEntry> cached(String key) {
        Cached c = cache.get(key);
        if ((c == null || System.currentTimeMillis() - c.at > plugin.cfg().leaderboardCacheSeconds * 1000L) && org.bukkit.Bukkit.isPrimaryThread()) top(key);
        return c == null ? List.of() : c.rows;
    }

    public void invalidate() { cache.clear(); }
}
