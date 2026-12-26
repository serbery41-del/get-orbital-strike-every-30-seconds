package com.apexpvp.arena;

import java.util.Locale;

/** Arena styles a kit can request (spec section 8). */
public enum ArenaTag {
    FLAT("Flat"), FLAT_BEDROCK("Flat Bedrock"), SUMO("Sumo"), MACE("Mace"), MACE_SKY("Mace Sky"), UHC("UHC"), SMP("SMP"), CRYSTAL("Crystal"), MOLE("Mole"),
    TERRAIN("Terrain");

    public final String pretty;

    ArenaTag(String pretty) { this.pretty = pretty; }

    public static ArenaTag parse(String s) {
        if (s == null) return null;
        try { return valueOf(s.trim().toUpperCase(Locale.ROOT).replace('-', '_')); } catch (IllegalArgumentException e) { return null; }
    }
}
