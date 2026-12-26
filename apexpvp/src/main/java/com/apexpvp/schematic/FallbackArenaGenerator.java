package com.apexpvp.schematic;

import java.util.Locale;

/**
 * Procedural arenas for every arena tag (spec section 9), used when no pasted schematic exists for a tag. Each design is
 * four-way mirror symmetric so neither spawn is favoured, uses a varied palette, contains no block entities or
 * redstone, and is scored by the same {@link QualityScorer} as imported schematics.
 */
public final class FallbackArenaGenerator {
    private FallbackArenaGenerator() {}

    public static final String[] TAGS = {"FLAT", "FLAT_BEDROCK", "SUMO", "MACE", "MACE_SKY", "UHC", "SMP", "CRYSTAL", "MOLE", "TERRAIN"};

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
            case "TERRAIN" -> biomeTerrain(Biome.PLAINS);
            case "TERRAIN_TAIGA" -> biomeTerrain(Biome.TAIGA);
            case "TERRAIN_DESERT" -> biomeTerrain(Biome.DESERT);
            case "TERRAIN_FOREST" -> biomeTerrain(Biome.FOREST);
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

    private enum Biome { PLAINS, TAIGA, DESERT, FOREST }

    /** Gentle rolling height from coarse+fine hash bumps and one mirrored hill; deterministic and four-way symmetric. */
    private static int terrainHeight(int dx, int dz, int salt) {
        double coarse = hash(dx / 6, dz / 6, 0, salt);
        double fine = hash(dx / 3, dz / 3, 5, salt + 4);
        double hill = Math.max(0, 1 - Math.hypot(dx - 16, dz - 16) / 9.0);
        return 5 + (int) Math.round(2.2 * coarse + 1.2 * fine + 2.0 * hill);
    }

    /** Natural vanilla-style terrain for Custom SMP queues, per biome. Four-way mirrored like every fallback. */
    private static BlockGrid biomeTerrain(Biome biome) {
        int n = 61, c = 30;
        BlockGrid.Builder b = new BlockGrid.Builder(n, 20, n);
        int salt = 41 + biome.ordinal() * 17;
        boolean desert = biome == Biome.DESERT;
        for (int dx = 0; dx <= c; dx++)
            for (int dz = 0; dz <= c; dz++) {
                int h = terrainHeight(dx, dz, salt);
                int d = Math.max(dx, dz);
                sym(b, c, dx, 0, dz, "bedrock");
                for (int y = 1; y <= h - 3; y++) {
                    double q = hash(dx, dz, y, salt);
                    String deep = desert
                        ? (q < 0.2 ? "sandstone" : q < 0.3 ? "smooth_sandstone" : "sand")
                        : (q < 0.15 ? "andesite" : q < 0.22 ? "gravel" : q < 0.27 ? "coal_ore" : "stone");
                    sym(b, c, dx, y, dz, deep);
                }
                sym(b, c, dx, h - 2, dz, desert ? "sandstone" : "dirt");
                sym(b, c, dx, h - 1, dz, desert ? "sand" : "dirt");
                double t = hash(dx, dz, h, salt + 1);
                String top;
                if (desert) top = t < 0.15 ? "red_sand" : "sand";
                else if (biome == Biome.TAIGA) top = t < 0.3 ? "podzol" : t < 0.4 ? "coarse_dirt" : "grass_block";
                else if (biome == Biome.FOREST) top = t < 0.18 ? "moss_block" : t < 0.28 ? "coarse_dirt" : t < 0.34 ? "podzol" : "grass_block";
                else top = t < 0.1 ? "coarse_dirt" : "grass_block";
                sym(b, c, dx, h, dz, top);
                if (!desert && top.equals("grass_block") && d < c - 1) {
                    double f = hash(dx, dz, h + 1, salt + 2);
                    if (f < 0.04) sym(b, c, dx, h + 1, dz, "short_grass");
                    else if (f < 0.055) sym(b, c, dx, h + 1, dz, biome == Biome.FOREST ? "fern" : "poppy");
                    else if (f < 0.07 && biome == Biome.PLAINS) sym(b, c, dx, h + 1, dz, "dandelion");
                }
                if (desert && d < c - 1) {
                    double f = hash(dx, dz, h + 1, salt + 2);
                    if (f < 0.012) sym(b, c, dx, h + 1, dz, "dead_bush");
                    else if (f > 0.985) {
                        int ch = 2 + (int) (hash(dx, dz, h + 2, salt + 5) * 2);
                        for (int y = h + 1; y <= h + ch; y++) sym(b, c, dx, y, dz, "cactus");
                    }
                }
                if (d == c) {
                    String wall = desert ? "sandstone" : (hash(dx, dz, h + 1, salt + 3) < 0.4 ? "mossy_cobblestone" : "cobblestone");
                    for (int y = h + 1; y <= h + 3; y++) sym(b, c, dx, y, dz, wall);
                    sym(b, c, dx, h + 4, dz, desert ? "smooth_sandstone_slab" : (biome == Biome.TAIGA ? "spruce_fence" : "oak_fence"));
                }
            }
        switch (biome) {
            case PLAINS -> {
                tree(b, c, 10, 20, terrainHeight(10, 20, salt), "oak_log", "oak_leaves[persistent=true]");
                tree(b, c, 20, 8, terrainHeight(20, 8, salt), "oak_log", "oak_leaves[persistent=true]");
            }
            case TAIGA -> {
                int[][] spots = {{8, 22}, {22, 8}, {6, 6}, {14, 24}, {24, 14}};
                for (int[] s : spots) tree(b, c, s[0], s[1], terrainHeight(s[0], s[1], salt), "spruce_log", "spruce_leaves[persistent=true]");
            }
            case FOREST -> {
                int[][] spots = {{8, 22}, {22, 8}, {6, 6}, {15, 25}, {25, 15}};
                for (int i = 0; i < spots.length; i++) {
                    boolean birch = i % 2 == 1;
                    tree(b, c, spots[i][0], spots[i][1], terrainHeight(spots[i][0], spots[i][1], salt),
                        birch ? "birch_log" : "oak_log", (birch ? "birch_leaves" : "oak_leaves") + "[persistent=true]");
                }
                int base = terrainHeight(18, 20, salt);
                symBox(b, c, 18, base + 1, 20, 19, base + 2, 21, "mossy_cobblestone");
            }
            case DESERT -> {
                int base = terrainHeight(20, 22, salt);
                for (int y = base + 1; y <= base + 3; y++) {
                    sym(b, c, 20, y, 22, "sandstone");
                    sym(b, c, 22, y, 20, "sandstone");
                }
                sym(b, c, 20, base + 4, 22, "glowstone");
                sym(b, c, 22, base + 4, 20, "glowstone");
            }
        }
        int sx = 6;
        int y = terrainHeight(c - sx, 0, salt) + 1;
        String id = "fallback_terrain" + (biome == Biome.PLAINS ? "" : "_" + biome.name().toLowerCase(Locale.ROOT));
        return b.spawns(new int[][]{{sx, y, c}, {n - 1 - sx, y, c}}).build(id, "ApexPvP", "generated");
    }

    private static BlockGrid crystal() {
        // Flat-bedrock fallback: flat dirt surface over 100 explodable dirt layers with bedrock
        // far below at the bottom — no obsidian surface. Border walls + glowstone cap only.
        int n = 55, c = 27;
        BlockGrid.Builder b = new BlockGrid.Builder(n, 112, n);
        for (int dx = 0; dx <= c; dx++)
            for (int dz = 0; dz <= c; dz++) {
                int d = Math.max(dx, dz);
                sym(b, c, dx, 0, dz, "bedrock");
                for (int y = 1; y <= 100; y++) sym(b, c, dx, y, dz, "dirt");
                if (d == c) {
                    for (int y = 101; y <= 108; y++) sym(b, c, dx, y, dz, "obsidian");
                    sym(b, c, dx, 109, dz, "glowstone");
                }
            }
        return b.spawns(new int[][]{{c - 21, 101, c}, {c + 21, 101, c}}).build("fallback_crystal", "ApexPvP", "generated");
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
