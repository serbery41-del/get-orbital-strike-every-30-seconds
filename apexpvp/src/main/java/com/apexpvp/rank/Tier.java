package com.apexpvp.rank;

/**
 * Tier ladder (spec section 12). Bounds are inclusive lower bounds on Elo; the tier "number" is 1 (best) to 5.
 */
public enum Tier {
    LT5("LT5", 5, 0, "<gray>"),
    HT5("HT5", 5, 900, "<gray>"),
    LT4("LT4", 4, 1000, "<green>"),
    HT4("HT4", 4, 1100, "<green>"),
    LT3("LT3", 3, 1200, "<aqua>"),
    HT3("HT3", 3, 1300, "<aqua>"),
    LT2("LT2", 2, 1400, "<light_purple>"),
    HT2("HT2", 2, 1500, "<light_purple>"),
    LT1("LT1", 1, 1650, "<gold>"),
    HT1("HT1", 1, 1800, "<gold>");

    private static final Tier[] VALUES = values();

    public final String label;
    public final int number;
    public final int floor;
    public final String colour;

    Tier(String label, int number, int floor, String colour) {
        this.label = label;
        this.number = number;
        this.floor = floor;
        this.colour = colour;
    }

    public static Tier of(int elo) {
        Tier t = LT5;
        for (Tier v : VALUES) if (elo >= v.floor) t = v;
        return t;
    }

    /** Exclusive upper bound, or Integer.MAX_VALUE for HT1. */
    public int ceiling() {
        return ordinal() + 1 < VALUES.length ? VALUES[ordinal() + 1].floor : Integer.MAX_VALUE;
    }

    public boolean isAbove(Tier other) { return ordinal() > other.ordinal(); }

    /** MiniMessage label such as {@code <aqua>HT3}. */
    public String mini() { return colour + label; }

    public String range() {
        int c = ceiling();
        return c == Integer.MAX_VALUE ? floor + "+" : floor + "–" + (c - 1);
    }
}
