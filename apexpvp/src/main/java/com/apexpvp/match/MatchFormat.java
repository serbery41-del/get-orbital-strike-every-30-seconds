package com.apexpvp.match;

import java.util.Locale;

/** Best-of formats (spec section 10). */
public enum MatchFormat {
    BO1(1), BO3(2), BO5(3);

    public final int winsNeeded;

    MatchFormat(int winsNeeded) { this.winsNeeded = winsNeeded; }

    public static MatchFormat parse(String s, MatchFormat def) {
        if (s == null) return def;
        try { return valueOf(s.trim().toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException e) { return def; }
    }

    public int maxRounds() { return winsNeeded * 2 - 1; }
}
