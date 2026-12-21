package dev.arena.homebase.core;

import java.util.*;
import org.bukkit.Material;

/** Pure parsing helpers (unit tested without a server). */
public final class Parse {
    private Parse() {}

    public static List<String> list(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String part : raw.split("[,\\n]")) { String t = part.trim(); if (!t.isEmpty()) out.add(t); }
        return out;
    }

    public static Set<Material> materials(String raw) {
        Set<Material> out = EnumSet.noneOf(Material.class);
        for (String name : list(raw)) {
            if (name.endsWith("*")) {
                String prefix = name.substring(0, name.length() - 1).toUpperCase(Locale.ROOT);
                for (Material m : Material.values()) if (!m.isLegacy() && m.name().startsWith(prefix)) out.add(m);
                continue;
            }
            if (name.startsWith("*")) {
                String suffix = name.substring(1).toUpperCase(Locale.ROOT);
                for (Material m : Material.values()) if (!m.isLegacy() && m.name().endsWith(suffix)) out.add(m);
                continue;
            }
            Material m = Material.matchMaterial(name);
            if (m != null) out.add(m);
        }
        return out;
    }

    /** "A:1, B:2" -> {A=1, B=2}; keys upper-cased. Bad numbers are skipped. */
    public static Map<String, Integer> pairs(String raw) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String part : list(raw)) {
            int c = part.lastIndexOf(':');
            if (c <= 0) continue;
            try { out.put(part.substring(0, c).trim().toUpperCase(Locale.ROOT), Integer.parseInt(part.substring(c + 1).trim())); }
            catch (NumberFormatException ignored) {}
        }
        return out;
    }

    /** 30s, 10m, 2h, 7d, 1w, perm -> milliseconds; -1 means permanent; throws on garbage. */
    public static long duration(String raw) {
        String t = raw.trim().toLowerCase(Locale.ROOT);
        if (t.equals("perm") || t.equals("permanent") || t.equals("forever")) return -1;
        if (t.length() < 2) throw new IllegalArgumentException("Use a duration like 30m, 2h, 7d or perm");
        long n;
        try { n = Long.parseLong(t.substring(0, t.length() - 1)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Use a duration like 30m, 2h, 7d or perm"); }
        if (n <= 0) throw new IllegalArgumentException("Duration must be positive");
        return switch (t.charAt(t.length() - 1)) {
            case 's' -> n * 1000L;
            case 'm' -> n * 60_000L;
            case 'h' -> n * 3_600_000L;
            case 'd' -> n * 86_400_000L;
            case 'w' -> n * 604_800_000L;
            default -> throw new IllegalArgumentException("Use a duration like 30m, 2h, 7d or perm");
        };
    }

    public static String human(long ms) {
        if (ms < 0) return "permanent";
        long s = ms / 1000;
        if (s < 60) return s + "s";
        if (s < 3600) return (s / 60) + "m " + (s % 60) + "s";
        if (s < 86400) return (s / 3600) + "h " + (s % 3600 / 60) + "m";
        return (s / 86400) + "d " + (s % 86400 / 3600) + "h";
    }

    /** Chunk coordinates in an outward square spiral, used by pregeneration. */
    public static List<int[]> spiral(int cx, int cz, int radius) {
        List<int[]> out = new ArrayList<>();
        out.add(new int[]{cx, cz});
        for (int r = 1; r <= radius; r++) {
            for (int x = -r; x <= r; x++) { out.add(new int[]{cx + x, cz - r}); out.add(new int[]{cx + x, cz + r}); }
            for (int z = -r + 1; z <= r - 1; z++) { out.add(new int[]{cx - r, cz + z}); out.add(new int[]{cx + r, cz + z}); }
        }
        return out;
    }
}
