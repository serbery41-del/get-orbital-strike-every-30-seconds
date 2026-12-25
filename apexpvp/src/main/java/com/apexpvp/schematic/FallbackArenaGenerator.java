package com.apexpvp.schematic;

import java.util.Locale;

/**
 * Procedural arenas for every arena tag (spec section 9), used when no pasted schematic exists for a tag. Each design is
 * four-way mirror symmetric so neither spawn is favoured, uses a varied palette, contains no block entities or
 * redstone, and is scored by the same {@link QualityScorer} as imported schematics.
 */
public final class FallbackArenaGenerator {
    private FallbackArenaGenerator() {}

    public static final String[] TAGS = {"FLAT", "SUMO", "MACE", "MACE_SKY", "UHC", "SMP", "CRYSTAL", "MOLE"};

    public static BlockGrid generate(String tag) {
        return switch (tag.toUpperCase(Locale.ROOT)) {
            case "FLAT" -> flat();
            case "SUMO" -> sumo();
            case "MACE" -> mace();
            case "MACE_SKY" -> maceSky();
            case "UHC" -> terrain(false);
            case "SMP" -> terrain(true);
            case "CRYSTAL", "FLAT_BEDROCK" -> crystal();
            case "MOLE" -> mole();
            default -> throw new IllegalArgumentException("Unknown arena tag " + tag);
        };
    }

    /** Deterministic value in [0,1) that depends only on |dx|,|dz| so mirrored cells agree. */
    static double hash(int ax, int az, int y, int salt) {
        long h = ax * 73428767L ^ az * 912931L ^ y * 4382893L ^ salt * 2654435761L;
        h ^= (h >>> 13);
        h *= 0x5DEECE66DL;
        h ^= (h >>> 17);
        return ((h & 0xFFFFFF) / (double) 0x1000000);
    }

    /** Sets a block in all four mirrored quadrants. dx/dz are offsets from the centre column. */
    private static void sym(BlockGrid.Builder b, int c, int dx, int y, int dz, String s) {
        b.set(c + dx, y, c + dz, s);
        b.set(c - dx, y, c + dz, s);
        b.set(c + dx, y, c - dz, s);
        b.set(c - dx, y, c - dz, s);
    }

    private static void symBox(BlockGrid.Builder b, int c, int dx1, int y1, int dz1, int dx2, int y2, int dz2, String s) {
        for (int y = y1; y <= y2; y++)
            for (int dx = dx1; dx <= dx2; dx++)
                for (int dz = dz1; dz <= dz2; dz++) sym(b, c, dx, y, dz, s);
    }

    private static BlockGrid flat() {
        int n = 63, c = 31;
        BlockGrid.Builder b = new BlockGrid.Builder(n, 12, n);
        for (int dx = 0; dx <= c; dx++)
            for (int dz = 0; dz <= c; dz++) {
                double r = Math.sqrt(dx * dx + dz * dz);
                int d = Math.max(dx, dz);
                sym(b, c, dx, 0, dz, "polished_deepslate");
                String top;
                if (r <= 1.5) top = "gold_block";
                else if (r <= 3.5) top = "chiseled_stone_bricks";
                else if ((r >= 9 && r < 10) || (r >= 18 && r < 19)) top = "polished_andesite";
                else if (d == 26) top = "polished_blackstone_bricks";
                else {
                    double h = hash(dx, dz, 1, 7);
                    top = h < 0.15 ? "cracked_stone_bricks" : h < 0.3 ? "mossy_stone_bricks" : ((dx + dz) & 1) == 0 ? "stone_bricks" : "andesite";
                }
                sym(b, c, dx, 1, dz, top);
                if (d == c) {
                    for (int y = 2; y <= 6; y++) {
                        String wall = (y == 4 && dx % 4 == 2 && dz % 4 == 2) ? "glass" : hash(dx, dz, y, 3) < 0.25 ? "mossy_stone_bricks" : "stone_bricks";
                        if (y == 4 && (dx % 4 == 2 || dz % 4 == 2) && d == c && Math.min(dx, dz) < c - 1) wall = "glass";
                        sym(b, c, dx, y, dz, wall);
                    }
                    if (((dx + dz) & 1) == 0) sym(b, c, dx, 7, dz, "stone_brick_slab");
                }
                if (d == c - 1 && (dx + dz) % 8 == 0) sym(b, c, dx, 2, dz, "lantern");
            }
        // Corner pillars.
        symBox(b, c, 11, 2, 11, 13, 5, 13, "polished_blackstone_bricks");
        symBox(b, c, 11, 6, 11, 13, 6, 13, "chiseled_polished_blackstone");
        sym(b, c, 12, 7, 12, "lantern");
        // Low cover walls on both axes.
        symBox(b, c, 19, 2, 0, 20, 3, 3, "polished_andesite");
        symBox(b, c, 0, 2, 19, 3, 3, 20, "polished_andesite");
        symBox(b, c, 19, 4, 0, 20, 4, 3, "andesite_slab");
        symBox(b, c, 0, 4, 19, 3, 4, 20, "andesite_slab");
        return b.spawns(new int[][]{{c - 25, 2, c}, {c + 25, 2, c}}).build("fallback_flat", "ApexPvP", "generated");
    }

    private static BlockGrid sumo() {
        int n = 25, c = 12;
        BlockGrid.Builder b = new BlockGrid.Builder(n, 9, n);
        for (int dx = 0; dx <= c; dx++)
            for (int dz = 0; dz <= c; dz++) {
                double r = Math.sqrt(dx * dx + dz * dz);
                if (r > 11.2) continue;
                String top;
                if (r <= 1.5) top = "chiseled_quartz_block";
                else if (r > 10) top = "red_terracotta";
                else if (r >= 9) top = "white_terracotta";
                else if (dx == 5 && dz <= 2) top = "black_concrete";
                else top = ((int) r) % 3 == 0 ? "smooth_quartz" : "quartz_block";
                sym(b, c, dx, 5, dz, top);
                if (r <= 10.5) sym(b, c, dx, 4, dz, "quartz_bricks");
                if (r <= 8) sym(b, c, dx, 3, dz, "polished_diorite");
                if (r <= 6) sym(b, c, dx, 2, dz, "stone_bricks");
                if (r <= 4) sym(b, c, dx, 1, dz, "polished_andesite");
                if (r <= 2) sym(b, c, dx, 0, dz, "sea_lantern");
                if (r <= 10.5 && r > 9.5 && (dx == 0 || dz == 0 || dx == dz)) sym(b, c, dx, 4, dz, "red_glazed_terracotta");
            }
        return b.spawns(new int[][]{{c - 5, 6, c}, {c + 5, 6, c}}).build("fallback_sumo", "ApexPvP", "generated");
    }

    private static BlockGrid mace() {
        int n = 71, c = 35;
        BlockGrid.Builder b = new BlockGrid.Builder(n, 34, n);
        for (int dx = 0; dx <= c; dx++)
            for (int dz = 0; dz <= c; dz++) {
                int d = Math.max(dx, dz);
                double r = Math.sqrt(dx * dx + dz * dz);
                sym(b, c, dx, 0, dz, "deepslate_tiles");
                String top;
                if (r <= 2.5) top = "chiseled_tuff_bricks";
                else if (r >= 11 && r < 12) top = "waxed_cut_copper";
                else if (d % 6 == 0) top = "tuff_bricks";
                else {
                    double h = hash(dx, dz, 1, 11);
                    top = h < 0.2 ? "tuff" : h < 0.6 ? "polished_tuff" : "smooth_stone";
                }
                sym(b, c, dx, 1, dz, top);
                if (d == c) {
                    for (int y = 2; y <= 4; y++) sym(b, c, dx, y, dz, y == 4 ? "tuff_brick_wall" : "polished_tuff");
                }
            }
        // Four climbing towers with landing platforms for wind-charge play.
        for (int y = 2; y <= 24; y++) symBox(b, c, 16, y, 16, 20, y, 20, (y % 6 == 0) ? "chiseled_tuff" : "tuff_bricks");
        symBox(b, c, 14, 25, 14, 22, 25, 22, "polished_tuff");
        for (int dx = 14; dx <= 22; dx++)
            for (int dz = 14; dz <= 22; dz++)
                if (dx == 14 || dx == 22 || dz == 14 || dz == 22) sym(b, c, dx, 26, dz, "tuff_brick_wall");
        sym(b, c, 18, 26, 18, "lantern");
        // Mid-height ledges on the inner faces.
        symBox(b, c, 14, 12, 17, 15, 12, 19, "waxed_cut_copper_slab");
        symBox(b, c, 17, 18, 14, 19, 18, 15, "waxed_cut_copper_slab");
        return b.spawns(new int[][]{{c - 28, 2, c}, {c + 28, 2, c}}).build("fallback_mace", "ApexPvP", "generated");
    }

    private static void island(BlockGrid.Builder b, int c, int dx, int top, int dz, int radius, int salt) {
        for (int ox = -radius; ox <= radius; ox++)
            for (int oz = -radius; oz <= radius; oz++) {
                double r = Math.sqrt(ox * ox + oz * oz);
                if (r > radius + 0.3) continue;
                int ax = Math.abs(dx + ox), az = Math.abs(dz + oz);
                double h = hash(ax, az, top, salt);
                sym(b, c, dx + ox, top, dz + oz, h < 0.2 ? "moss_block" : "grass_block");
                if (h > 0.85 && r < radius - 1) sym(b, c, dx + ox, top + 1, dz + oz, "short_grass");
                int depth = (int) Math.round((radius - r) * 1.2) + 1;
                for (int k = 1; k <= depth; k++) {
                    String s = k <= 2 ? (hash(ax, az, top - k, salt) < 0.3 ? "coarse_dirt" : "dirt")
                        : (hash(ax, az, top - k, salt + 1) < 0.35 ? "andesite" : hash(ax, az, top - k, salt + 2) < 0.2 ? "tuff" : "stone");
                    sym(b, c, dx + ox, top - k, dz + oz, s);
                }
            }
    }

    private static BlockGrid maceSky() {
        int n = 61, c = 30;
        BlockGrid.Builder b = new BlockGrid.Builder(n, 30, n);
        island(b, c, 0, 16, 0, 8, 1);
        island(b, c, 16, 22, 16, 5, 2);
        island(b, c, 22, 12, 0, 6, 3);
        island(b, c, 0, 12, 22, 6, 3);
        island(b, c, 11, 14, 0, 2, 4);
        island(b, c, 0, 14, 11, 2, 4);
        // Mossy ruins on the centre island.
        symBox(b, c, 4, 17, 4, 4, 19, 4, "mossy_cobblestone");
        sym(b, c, 4, 20, 4, "cobblestone_slab");
        sym(b, c, 16, 23, 16, "lantern");
        return b.spawns(new int[][]{{c - 22, 13, c}, {c + 22, 13, c}}).build("fallback_mace_sky", "ApexPvP", "generated");
    }

    private static int height(int dx, int dz, boolean smp) {
        double hill = Math.max(0, 1 - Math.hypot(dx - 15, dz - 15) / 7.0);
        double ridge = smp ? Math.max(0, 1 - Math.hypot(dx - 0, dz - 24) / 5.0) : 0;
        return 4 + (int) Math.round(3 * hill + 2 * ridge);
    }

    private static void tree(BlockGrid.Builder b, int c, int dx, int dz, int ground, String log, String leaves) {
        for (int y = ground + 1; y <= ground + 4; y++) sym(b, c, dx, y, dz, log);
        for (int ox = -2; ox <= 2; ox++)
            for (int oz = -2; oz <= 2; oz++) {
                if (Math.abs(ox) == 2 && Math.abs(oz) == 2) continue;
                for (int y = ground + 3; y <= ground + 4; y++) if (ox != 0 || oz != 0) sym(b, c, dx + ox, y, dz + oz, leaves);
                if (Math.abs(ox) <= 1 && Math.abs(oz) <= 1) sym(b, c, dx + ox, ground + 5, dz + oz, leaves);
            }
    }

    private static BlockGrid terrain(boolean smp) {
        int n = 61, c = 30;
        BlockGrid.Builder b = new BlockGrid.Builder(n, 18, n);
        int salt = smp ? 21 : 13;
        for (int dx = 0; dx <= c; dx++)
            for (int dz = 0; dz <= c; dz++) {
                int h = height(dx, dz, smp);
                int d = Math.max(dx, dz);
                sym(b, c, dx, 0, dz, "bedrock");
                for (int y = 1; y <= h - 3; y++) {
                    double q = hash(dx, dz, y, salt);
                    sym(b, c, dx, y, dz, q < 0.15 ? "andesite" : q < 0.25 ? "diorite" : q < 0.3 ? "coal_ore" : "stone");
                }
                sym(b, c, dx, h - 2, dz, "dirt");
                sym(b, c, dx, h - 1, dz, "dirt");
                double t = hash(dx, dz, h, salt + 1);
                String top;
                if (smp && (dx <= 1 || dz <= 1) && d < c - 1) top = "dirt_path";
                else if (smp) top = t < 0.12 ? "podzol" : t < 0.22 ? "moss_block" : t < 0.3 ? "coarse_dirt" : "grass_block";
                else top = t < 0.1 ? "coarse_dirt" : t < 0.16 ? "podzol" : "grass_block";
                sym(b, c, dx, h, dz, top);
                if (top.equals("grass_block") && d < c - 1) {
                    double f = hash(dx, dz, h + 1, salt + 2);
                    if (f < 0.05) sym(b, c, dx, h + 1, dz, "short_grass");
                    else if (f < 0.07) sym(b, c, dx, h + 1, dz, smp ? "cornflower" : "poppy");
                    else if (f < 0.08) sym(b, c, dx, h + 1, dz, "dandelion");
                }
                if (d == c) {
                    for (int y = h + 1; y <= h + 3; y++) sym(b, c, dx, y, dz, hash(dx, dz, y, salt + 3) < 0.4 ? "mossy_cobblestone" : "cobblestone");
                    sym(b, c, dx, h + 4, dz, smp ? "spruce_fence" : "oak_fence");
                }
            }
        String log = smp ? "birch_log" : "oak_log", leaves = (smp ? "birch_leaves" : "oak_leaves") + "[persistent=true]";
        int[][] trees = {{8, 22}, {22, 8}, {6, 6}};
        for (int[] t : trees) tree(b, c, t[0], t[1], height(t[0], t[1], smp), log, leaves);
        if (smp) {
            // Small symmetric ruins with a hay roof corner and a lantern post at each.
            for (int y = 5; y <= 7; y++) {
                for (int k = 0; k <= 4; k++) {
                    String s = y == 7 ? "oak_planks" : hash(k, y, 0, 31) < 0.4 ? "mossy_stone_bricks" : "stone_bricks";
                    sym(b, c, 20 + k, y, 22, s);
                    sym(b, c, 20, y, 22 + k, s);
                }
                sym(b, c, 20, y, 22, "spruce_log");
            }
            sym(b, c, 23, 5, 24, "hay_block");
            sym(b, c, 2, 5, 12, "spruce_fence");
            sym(b, c, 2, 6, 12, "lantern");
        }
        int sx = 6;
        int y = height(c - sx, 0, smp) + 1;
        return b.spawns(new int[][]{{sx, y, c}, {n - 1 - sx, y, c}}).build(smp ? "fallback_smp" : "fallback_uhc", "ApexPvP", "generated");
    }

    private static BlockGrid crystal() {
        int n = 55, c = 27;
        BlockGrid.Builder b = new BlockGrid.Builder(n, 12, n);
        for (int dx = 0; dx <= c; dx++)
            for (int dz = 0; dz <= c; dz++) {
                int d = Math.max(dx, dz);
                double r = Math.sqrt(dx * dx + dz * dz);
                sym(b, c, dx, 0, dz, "bedrock");
                sym(b, c, dx, 1, dz, hash(dx, dz, 1, 41) < 0.3 ? "deepslate" : "cobbled_deepslate");
                String top;
                if (r <= 2.2) top = "crying_obsidian";
                else if (r >= 7 && r < 8) top = "obsidian";
                else if (r >= 15 && r < 16) top = "polished_blackstone_bricks";
                else {
                    double h = hash(dx, dz, 2, 43);
                    top = h < 0.08 ? "gilded_blackstone" : h < 0.45 ? "blackstone" : "polished_blackstone";
                }
                sym(b, c, dx, 2, dz, top);
                if (d == c) {
                    for (int y = 3; y <= 7; y++) sym(b, c, dx, y, dz, (dx % 6 == 3 || dz % 6 == 3) && y == 5 ? "crying_obsidian" : "obsidian");
                    sym(b, c, dx, 8, dz, "polished_blackstone_brick_wall");
                }
            }
        symBox(b, c, 22, 3, 22, 24, 9, 24, "polished_blackstone_bricks");
        sym(b, c, 23, 10, 23, "soul_lantern");
        symBox(b, c, 10, 3, 10, 11, 3, 11, "blackstone");
        symBox(b, c, 10, 4, 10, 10, 4, 10, "blackstone_slab");
        return b.spawns(new int[][]{{c - 21, 3, c}, {c + 21, 3, c}}).build("fallback_crystal", "ApexPvP", "generated");
    }

    private static BlockGrid mole() {
        int n = 45, c = 22;
        BlockGrid.Builder b = new BlockGrid.Builder(n, 22, n);
        for (int dx = 0; dx <= c; dx++)
            for (int dz = 0; dz <= c; dz++) {
                sym(b, c, dx, 0, dz, "bedrock");
                for (int y = 1; y <= 19; y++) {
                    double q = hash(dx, dz, y, 51);
                    String s;
                    if (y <= 5) s = q < 0.05 ? "deepslate_iron_ore" : "deepslate";
                    else if (y <= 13) s = q < 0.12 ? "andesite" : q < 0.2 ? "tuff" : q < 0.26 ? "granite" : q < 0.3 ? "coal_ore" : q < 0.32 ? "copper_ore" : "stone";
                    else if (y <= 18) s = q < 0.18 ? "gravel" : "dirt";
                    else s = q < 0.12 ? "coarse_dirt" : "grass_block";
                    sym(b, c, dx, y, dz, s);
                }
            }
        // Spawn chambers, lit from the ceiling, 36 blocks apart.
        symBox(b, c, 17, 7, 0, 19, 9, 1, "air");
        sym(b, c, 18, 10, 0, "glowstone");
        return b.spawns(new int[][]{{c - 18, 7, c}, {c + 18, 7, c}}).build("fallback_mole", "ApexPvP", "generated");
    }
}
