package dev.arena.homebase.common;

import java.util.*;

/**
 * The army catalogue shown on the Armies tab, shared by the Paper plugin and the Fabric mod.
 * arches are bot archetype names, used in turn; commander is the trim of the first soldier.
 */
public record ArmyType(String id, String label, String icon, String description, List<String> arches, String trim, String commanderTrim) {
    public static final List<ArmyType> ALL = List.of(
        new ArmyType("null", "Null Army", "ENDER_EYE", "black-skinned NULL that blink behind you and wither on hit", List.of("NULL"), null, null),
        new ArmyType("clown", "Clown Army", "REDSTONE", "clown trims, cobwebs and lava; the leader wears the clown kit", List.of("CLOWN"), "redstone", null),
        new ArmyType("kingdom", "Nether Kingdom", "NETHERITE_CHESTPLATE", "stacked netherite with totems, Silence trim", List.of("STACKED"), "redstone", "gold"),
        new ArmyType("spears", "Spear Legion", "TRIDENT", "lunging spear fighters", List.of("SPEAR"), "amethyst", "gold"),
        new ArmyType("archers", "Archer Guard", "BOW", "kite at range and lead their shots", List.of("ARCHER"), "emerald", "gold"),
        new ArmyType("maces", "Mace Brigade", "MACE", "wind-burst jumps into smash attacks", List.of("MACE"), "copper", "gold"),
        new ArmyType("slayers", "Slayer Squad", "NETHERITE_SWORD", "semi-invisible assassins that crit from behind", List.of("SLAYER"), null, null),
        new ArmyType("mixed", "Grand Army", "NETHER_STAR", "stacked, archers, maces and spears together", List.of("STACKED", "ARCHER", "MACE", "SPEAR"), "iron", "gold"));

    public static ArmyType get(String id) {
        for (ArmyType a : ALL) if (a.id.equalsIgnoreCase(id)) return a;
        return null;
    }
    public static String ids() { return String.join(", ", ALL.stream().map(ArmyType::id).toList()); }
    public String arch(int index) { return arches.get(Math.floorMod(index, arches.size())); }

    /** Offset of soldier i in a block formation of n: {sideways, forwards}. */
    public static double[] slot(int i, int n) {
        int cols = Math.max(1, (int) Math.ceil(Math.sqrt(n)));
        return new double[]{(i % cols - (cols - 1) / 2.0) * 1.6, (i / cols) * 1.6};
    }
}
