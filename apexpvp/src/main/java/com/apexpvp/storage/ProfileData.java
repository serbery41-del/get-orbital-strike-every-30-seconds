package com.apexpvp.storage;

import java.util.*;

/** Everything persisted for one player. Lives in the profile cache while the player is online. */
public final class ProfileData {
    public final UUID uuid;
    public String name;
    public int kills, deaths, wins, losses, matches, streak, bestStreak;
    public long firstJoin, lastSeen;
    public String settingsRaw = "";
    public final Map<String, KitRating> ratings = new HashMap<>();
    /** Raw layout blobs keyed by {@code kitId + ":" + preset} (preset 0 = active layout, 1-3 = saved presets). */
    public final Map<String, String> layouts = new HashMap<>();

    public ProfileData(UUID uuid, String name) {
        this.uuid = uuid;
        this.name = name;
        firstJoin = lastSeen = System.currentTimeMillis();
    }

    public KitRating rating(String kitId, int defaultElo) {
        return ratings.computeIfAbsent(kitId, k -> new KitRating(k, defaultElo));
    }

    /** Average Elo over kits with at least one ranked game, or the default when none. */
    public int globalElo(int defaultElo) {
        int n = 0;
        long sum = 0;
        for (KitRating r : ratings.values()) if (r.games > 0) { sum += r.elo; n++; }
        return n == 0 ? defaultElo : (int) (sum / n);
    }

    public double kdr() { return deaths == 0 ? kills : kills / (double) deaths; }

    /** Deep copy for the database thread. */
    public ProfileData snapshot() {
        ProfileData p = new ProfileData(uuid, name);
        p.kills = kills; p.deaths = deaths; p.wins = wins; p.losses = losses; p.matches = matches; p.streak = streak; p.bestStreak = bestStreak;
        p.firstJoin = firstJoin; p.lastSeen = lastSeen; p.settingsRaw = settingsRaw;
        for (KitRating r : ratings.values()) p.ratings.put(r.kitId, r.copy());
        return p;
    }
}
