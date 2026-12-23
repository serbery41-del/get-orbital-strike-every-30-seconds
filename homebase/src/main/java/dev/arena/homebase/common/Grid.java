package dev.arena.homebase.common;

import java.util.*;
import java.util.function.Predicate;

/**
 * Buckets things by 16x16 column so a bot only looks at enemies near it instead of at every bot on the server.
 * Positions are a snapshot taken when the thing was added.
 */
public final class Grid<T> {
    private record Entry<T>(T value, double x, double y, double z) {}
    private final Map<Long, List<Entry<T>>> cells = new HashMap<>();

    private static long key(int cx, int cz) { return ((long) cx << 32) ^ (cz & 0xffffffffL); }

    public void add(double x, double y, double z, T value) {
        cells.computeIfAbsent(key((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4), k -> new ArrayList<>()).add(new Entry<>(value, x, y, z));
    }

    public boolean isEmpty() { return cells.isEmpty(); }

    /** Closest accepted thing within radius, searching rings of cells outwards and stopping as soon as nothing closer can exist. */
    public T nearest(double x, double y, double z, double radius, Predicate<T> accept) {
        int cx = (int) Math.floor(x) >> 4, cz = (int) Math.floor(z) >> 4, rings = (int) Math.ceil(radius / 16);
        T best = null;
        double bestD = radius * radius;
        for (int r = 0; r <= rings; r++) {
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                List<Entry<T>> list = cells.get(key(cx + dx, cz + dz));
                if (list == null) continue;
                for (Entry<T> e : list) {
                    double ex = e.x - x, ey = e.y - y, ez = e.z - z, d = ex * ex + ey * ey + ez * ez;
                    if (d < bestD && accept.test(e.value)) { bestD = d; best = e.value; }
                }
            }
            // Anything in a further ring is at least r*16 blocks away.
            if (best != null && bestD <= (r * 16.0) * (r * 16.0)) break;
        }
        return best;
    }
}
