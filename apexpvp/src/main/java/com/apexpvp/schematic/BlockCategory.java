package com.apexpvp.schematic;

import java.util.Set;

/** String-only block classification so scoring and parsing stay testable without a server. */
public final class BlockCategory {
    private BlockCategory() {}

    private static final Set<String> TILE = Set.of("chest", "trapped_chest", "barrel", "furnace", "blast_furnace", "smoker", "hopper",
        "dispenser", "dropper", "spawner", "trial_spawner", "vault", "beacon", "brewing_stand", "enchanting_table", "jukebox",
        "lectern", "shulker_box", "ender_chest", "chiseled_bookshelf", "decorated_pot", "crafter", "command_block",
        "chain_command_block", "repeating_command_block", "structure_block", "jigsaw", "conduit", "bell", "campfire",
        "soul_campfire", "comparator", "daylight_detector", "sculk_sensor", "calibrated_sculk_sensor", "sculk_shrieker",
        "sculk_catalyst", "bee_nest", "beehive", "end_gateway", "end_portal", "moving_piston", "creaking_heart");
    private static final Set<String> REDSTONE = Set.of("redstone_wire", "repeater", "comparator", "observer", "piston", "sticky_piston",
        "redstone_torch", "redstone_wall_torch", "lever", "dispenser", "dropper", "hopper", "daylight_detector", "tripwire",
        "tripwire_hook", "target", "redstone_lamp", "note_block", "tnt", "crafter", "sculk_sensor", "calibrated_sculk_sensor");
    private static final Set<String> HAZARD = Set.of("lava", "fire", "soul_fire", "magma_block", "cactus", "sweet_berry_bush",
        "wither_rose", "powder_snow", "tnt", "campfire", "soul_campfire", "pointed_dripstone", "end_portal", "nether_portal",
        "end_gateway", "cobweb");
    private static final Set<String> FALLING = Set.of("sand", "red_sand", "gravel", "suspicious_sand", "suspicious_gravel", "anvil",
        "chipped_anvil", "damaged_anvil", "dragon_egg", "pointed_dripstone", "scaffolding");
    private static final Set<String> LIGHT = Set.of("glowstone", "sea_lantern", "shroomlight", "lantern", "soul_lantern", "torch",
        "wall_torch", "soul_torch", "soul_wall_torch", "end_rod", "jack_o_lantern", "redstone_lamp", "froglight", "ochre_froglight",
        "verdant_froglight", "pearlescent_froglight", "beacon", "light", "crying_obsidian", "magma_block", "lava", "campfire",
        "soul_campfire", "copper_bulb", "sea_pickle", "candle");

    public static String base(String state) {
        int b = state.indexOf('[');
        String s = b < 0 ? state : state.substring(0, b);
        int c = s.indexOf(':');
        return c < 0 ? s : s.substring(c + 1);
    }

    public static boolean isAir(String state) {
        String b = base(state);
        return b.equals("air") || b.equals("cave_air") || b.equals("void_air") || b.equals("structure_void");
    }

    public static boolean isLiquid(String state) {
        String b = base(state);
        return b.equals("water") || b.equals("lava") || b.equals("bubble_column") || state.contains("waterlogged=true");
    }

    public static boolean isTile(String state) {
        String b = base(state);
        return TILE.contains(b) || b.endsWith("shulker_box") || b.endsWith("_sign") || b.endsWith("_banner") || b.endsWith("_bed")
            || b.endsWith("_head") || b.endsWith("_skull") || b.endsWith("_hanging_sign") || b.endsWith("_copper_bulb");
    }

    public static boolean isRedstone(String state) {
        String b = base(state);
        return REDSTONE.contains(b) || b.endsWith("_pressure_plate") || b.endsWith("_button") || b.endsWith("_rail") || b.equals("rail");
    }

    public static boolean isHazard(String state) { return HAZARD.contains(base(state)); }

    public static boolean isFalling(String state) {
        String b = base(state);
        return FALLING.contains(b) || b.endsWith("concrete_powder");
    }

    public static boolean isLight(String state) {
        String b = base(state);
        return LIGHT.contains(b) || b.endsWith("froglight") || b.endsWith("candle") || b.endsWith("_lantern");
    }

    /** Blocks a player can stand on and that block sight lines. */
    public static boolean isSolid(String state) {
        if (isAir(state)) return false;
        String b = base(state);
        if (isLiquid(state) && !state.contains("waterlogged=true")) return false;
        if (b.endsWith("_carpet") || b.endsWith("_pressure_plate") || b.endsWith("_button") || b.endsWith("torch") || b.endsWith("_sign")
            || b.endsWith("_banner") || b.endsWith("rail") || b.endsWith("_sapling") || b.endsWith("flower") || b.endsWith("_tulip")
            || b.equals("short_grass") || b.equals("tall_grass") || b.equals("grass") || b.equals("fern") || b.equals("large_fern")
            || b.equals("dead_bush") || b.equals("vine") || b.equals("light") || b.equals("barrier") || b.equals("fire")
            || b.equals("redstone_wire") || b.equals("tripwire") || b.equals("cobweb") || b.equals("snow") || b.equals("ladder")
            || b.equals("dandelion") || b.equals("poppy") || b.equals("lever") || b.equals("seagrass") || b.equals("kelp")
            || b.equals("kelp_plant") || b.equals("sugar_cane") || b.equals("moss_carpet") || b.equals("structure_void"))
            return false;
        return true;
    }

    /** Glass-like blocks: solid to walk on but do not block sight. */
    public static boolean isTransparent(String state) {
        String b = base(state);
        return b.contains("glass") || b.equals("barrier") || b.endsWith("_leaves") || b.equals("ice") || b.endsWith("iron_bars")
            || b.endsWith("_fence") || b.endsWith("_fence_gate") || b.endsWith("_wall") || b.equals("chain") || b.endsWith("_chain");
    }
}
