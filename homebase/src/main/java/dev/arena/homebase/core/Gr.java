package dev.arena.homebase.core;

import java.util.*;
import org.bukkit.GameRule;
import org.bukkit.World;

/** GameRule helpers that never assume a particular rule name exists. */
public final class Gr {
    private Gr() {}

    @SuppressWarnings("unchecked")
    public static <T> GameRule<T> find(Class<T> type, String... names) {
        for (String n : names) {
            GameRule<?> r = GameRule.getByName(n);
            if (r != null && r.getType() == type) return (GameRule<T>) r;
        }
        return null;
    }

    /** One entry per distinct rule name that the running server actually accepts, sorted. */
    public static List<GameRule<?>> all() {
        World probe = org.bukkit.Bukkit.getWorlds().isEmpty() ? null : org.bukkit.Bukkit.getWorlds().get(0);
        Map<String, GameRule<?>> m = new TreeMap<>();
        for (GameRule<?> r : GameRule.values()) {
            if (r.getType() != Boolean.class && r.getType() != Integer.class) continue;
            if (probe != null) { try { probe.getGameRuleValue(r); } catch (RuntimeException invalid) { continue; } }
            m.putIfAbsent(r.getName(), r);
        }
        return new ArrayList<>(m.values());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean set(World w, GameRule<?> rule, String raw) {
        try {
            if (rule.getType() == Boolean.class) return w.setGameRule((GameRule) rule, Boolean.parseBoolean(raw.trim()));
            if (rule.getType() == Integer.class) return w.setGameRule((GameRule) rule, Integer.parseInt(raw.trim()));
        } catch (Exception ignored) {}
        return false;
    }

    public static String get(World w, GameRule<?> rule) {
        try {
            Object v = w.getGameRuleValue(rule);
            return v == null ? "" : String.valueOf(v);
        } catch (RuntimeException invalid) { return ""; }
    }
}
