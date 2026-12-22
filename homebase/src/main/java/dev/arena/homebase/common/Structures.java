package dev.arena.homebase.common;

import dev.arena.homebase.edit.Litematic;
import java.util.*;

/** Small builds generated in code, so both editions have arenas and forts without extra files. */
public final class Structures {
    private Structures() {}
    public static final List<String> NAMES = List.of("war_arena", "null_fort", "clown_circus");

    public static Litematic build(String name) {
        return switch (name) {
            case "war_arena" -> arena();
            case "null_fort" -> fort();
            case "clown_circus" -> circus();
            default -> null;
        };
    }

    private static final class Canvas {
        final int sx, sy, sz;
        final Map<Integer, Integer> blocks = new TreeMap<>();
        final List<String> palette = new ArrayList<>();
        Canvas(int sx, int sy, int sz) { this.sx = sx; this.sy = sy; this.sz = sz; }
        void set(int x, int y, int z, String state) {
            if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) return;
            String s = "minecraft:" + state;
            int i = palette.indexOf(s);
            if (i < 0) { i = palette.size(); palette.add(s); }
            blocks.put((y * sz + z) * sx + x, i);
        }
        Litematic done(String name) {
            int[] pos = new int[blocks.size()], pal = new int[blocks.size()];
            int k = 0;
            for (Map.Entry<Integer, Integer> e : blocks.entrySet()) { pos[k] = e.getKey(); pal[k++] = e.getValue(); }
            return Litematic.of(name, "Homebase", sx, sy, sz, palette, pos, pal);
        }
    }

    /** A 49x49 floor with a walled rim, two team ends and lit corners. */
    private static Litematic arena() {
        Canvas c = new Canvas(49, 7, 49);
        for (int x = 0; x < 49; x++) for (int z = 0; z < 49; z++) {
            c.set(x, 0, z, x == 24 ? "gilded_blackstone" : (x + z) % 7 == 0 ? "cracked_polished_blackstone_bricks" : "polished_blackstone_bricks");
            if (x == 0 || z == 0 || x == 48 || z == 48) {
                for (int y = 1; y <= 4; y++) c.set(x, y, z, "blackstone");
                if ((x + z) % 2 == 0) c.set(x, 5, z, "blackstone");
                if ((x + z) % 8 == 0) c.set(x, 4, z, "shroomlight");
            }
        }
        for (int z = 20; z <= 28; z++) { c.set(3, 0, z, "crying_obsidian"); c.set(45, 0, z, "redstone_block"); }
        for (int[] p : new int[][]{{12, 12}, {12, 36}, {36, 12}, {36, 36}})
            for (int y = 1; y <= 3; y++) c.set(p[0], y, p[1], y == 3 ? "shroomlight" : "polished_basalt");
        return c.done("war_arena");
    }

    /** An obsidian keep with four towers and a gate facing -z. */
    private static Litematic fort() {
        Canvas c = new Canvas(31, 14, 31);
        for (int x = 0; x < 31; x++) for (int z = 0; z < 31; z++) {
            c.set(x, 0, z, (x * 7 + z * 3) % 11 == 0 ? "crying_obsidian" : "obsidian");
            boolean wall = x == 2 || z == 2 || x == 28 || z == 28;
            if (wall && x >= 2 && z >= 2 && x <= 28 && z <= 28) {
                for (int y = 1; y <= 6; y++) if (!(z == 2 && x >= 13 && x <= 17 && y <= 4)) c.set(x, y, z, "obsidian");
                if ((x + z) % 2 == 0) c.set(x, 7, z, "crying_obsidian");
            }
        }
        for (int[] t : new int[][]{{0, 0}, {26, 0}, {0, 26}, {26, 26}})
            for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
                boolean edge = x == 0 || z == 0 || x == 4 || z == 4;
                if (edge) for (int y = 1; y <= 10; y++) c.set(t[0] + x, y, t[1] + z, y % 5 == 0 ? "crying_obsidian" : "obsidian");
                c.set(t[0] + x, 11, t[1] + z, "purpur_block");
                if (edge && (x + z) % 2 == 0) c.set(t[0] + x, 12, t[1] + z, "purpur_pillar");
                if (x == 2 && z == 2) c.set(t[0] + x, 12, t[1] + z, "sea_lantern");
            }
        return c.done("null_fort");
    }

    /** A striped red-and-white tent with an open front. */
    private static Litematic circus() {
        Canvas c = new Canvas(33, 19, 33);
        for (int x = 0; x < 33; x++) for (int z = 0; z < 33; z++) {
            double dx = x - 16, dz = z - 16, d = Math.sqrt(dx * dx + dz * dz);
            if (d > 16) continue;
            c.set(x, 0, z, d < 6 ? "red_concrete" : "smooth_sandstone");
            String stripe = ((int) Math.floor((Math.atan2(dz, dx) + Math.PI) / (Math.PI / 8))) % 2 == 0 ? "red_wool" : "white_wool";
            if (d > 14.8) for (int y = 1; y <= 7; y++) if (!(dz < -12 && Math.abs(dx) <= 3 && y <= 5)) c.set(x, y, z, stripe);
            int roof = 8 + (int) Math.round((16 - d) * 0.6);
            c.set(x, roof, z, stripe);
            if (d > 15) c.set(x, 8, z, stripe);
        }
        for (int y = 1; y <= 17; y++) c.set(16, y, 16, "stripped_oak_log");
        c.set(16, 18, 16, "shroomlight");
        return c.done("clown_circus");
    }
}
