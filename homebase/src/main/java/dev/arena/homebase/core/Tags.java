package dev.arena.homebase.core;

import java.util.*;

/** Shared combat-tag state, filled by the Combat log feature and read by others (Look up, commands, elytra). */
public final class Tags {
    private final Map<UUID, Long> until = new HashMap<>();
    public void tag(UUID id, long ms) { until.put(id, System.currentTimeMillis() + ms); }
    public void clear(UUID id) { until.remove(id); }
    public long remaining(UUID id) {
        Long t = until.get(id);
        if (t == null) return 0;
        long left = t - System.currentTimeMillis();
        if (left <= 0) { until.remove(id); return 0; }
        return left;
    }
    public boolean tagged(UUID id) { return remaining(id) > 0; }
    public Set<UUID> all() { return new HashSet<>(until.keySet()); }
}
