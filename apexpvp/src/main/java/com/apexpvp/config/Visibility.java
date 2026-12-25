package com.apexpvp.config;

/** Who a player can see in the lobby. */
public enum Visibility {
    ALL, PARTY_ONLY, NONE;

    public static Visibility parse(String s, Visibility def) {
        if (s == null) return def;
        try { return valueOf(s.trim().toUpperCase(java.util.Locale.ROOT)); } catch (IllegalArgumentException e) { return def; }
    }

    public String pretty() {
        return switch (this) { case ALL -> "Everyone"; case PARTY_ONLY -> "Party only"; case NONE -> "Nobody"; };
    }
}
