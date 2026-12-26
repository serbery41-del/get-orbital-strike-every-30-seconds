package com.apexpvp.schematic;

import java.util.*;

/** Guesses which arena tags a schematic suits, from its shape and palette. Pure and unit tested. */
public final class TagSuggester {
    private TagSuggester() {}

    public static List<String> suggest(BlockGrid g) {
        List<String> out = new ArrayList<>();
        if (g.blocks() == 0) return out;
        Map<String, Integer> counts = new HashMap<>();
        for (int p : g.pal) counts.merge(g.blockName(p).replace("minecraft:", ""), 1, Integer::sum);
        double n = g.blocks();
        int crystalish = 0, terrain = 0, built = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            String b = e.getKey();
            if (b.contains("obsidian") || b.contains("blackstone") || b.equals("bedrock")) crystalish += e.getValue();
            if (b.equals("grass_block") || b.equals("dirt") || b.equals("coarse_dirt") || b.equals("podzol") || b.equals("moss_block")) terrain += e.getValue();
            if (b.endsWith("_planks") || b.endsWith("_log") || b.contains("cobblestone") || b.endsWith("_bricks")) built += e.getValue();
        }
        double fill = n / g.volume();
        boolean[] solid = SpawnFinder.solidMask(g);
        int standable = 0;
        for (int z = 0; z < g.sizeZ; z++) for (int x = 0; x < g.sizeX; x++) if (SpawnFinder.standableY(g, solid, x, z) > 0) standable++;
        double coverage = standable / (double) (g.sizeX * g.sizeZ);
        int longSide = Math.max(g.sizeX, g.sizeZ);
        // Flat-bedrock shape: bedrock sheet along the bottom, dirt-dominant fill, flat standable top.
        // BlockGrid.pos holds dense linear indices (see BlockGrid.pack/y).
        int bottomBedrock = 0, bottomTotal = 0;
        for (int i = 0; i < g.pos.length; i++) {
            if (g.y(g.pos[i]) != 0) continue;
            bottomTotal++;
            if (g.blockName(g.pal[i]).equals("minecraft:bedrock")) bottomBedrock++;
        }
        boolean flatBedrock = bottomTotal > 0 && bottomBedrock > bottomTotal * 0.5
            && counts.getOrDefault("dirt", 0) / n > 0.5 && coverage > 0.8;
        if (longSide <= 31) out.add("SUMO");
        if (fill > 0.55 && g.sizeY >= 10 && !flatBedrock) out.add("MOLE");
        if (coverage < 0.45 && g.sizeY >= 16) out.add("MACE_SKY");
        else if (g.sizeY >= 24 && longSide >= 40 && !flatBedrock) out.add("MACE");
        if (crystalish / n > 0.1) out.add("CRYSTAL");
        if (flatBedrock) out.add("FLAT_BEDROCK");
        else if (terrain / n > 0.2) {
            out.add(built / n > 0.04 ? "SMP" : "UHC");
            out.add("TERRAIN");
        }
        if (out.isEmpty() || (out.size() == 1 && out.contains("CRYSTAL"))) out.add("FLAT");
        return out;
    }
}
