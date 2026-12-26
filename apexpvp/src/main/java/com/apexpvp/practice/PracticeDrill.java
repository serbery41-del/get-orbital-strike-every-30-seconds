package com.apexpvp.practice;

/** Solo training drills against the practice bot (Minemen-style Modern Practice: bots + technique drills). */
public enum PracticeDrill {
    LUNGE("Spear Lunge", "<aqua>Land lunging spear hits on a strafing bot. Perfect hits connect at 2–4.5 blocks."),
    SLAM("Stun Slam", "<gold>Wind-charge up and mace-slam down. A slam right after a lunge hit is a Stun Slam — chain them."),
    SPAR("Free Spar", "<red>A sparring bot that approaches, strafes and hits back. Warm up or grind combos.");

    public final String label;
    public final String blurb;

    PracticeDrill(String label, String blurb) {
        this.label = label;
        this.blurb = blurb;
    }

    public static PracticeDrill parse(String s) {
        if (s == null) return null;
        return switch (s.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "lunge", "lunges", "spear", "spear-lunge" -> LUNGE;
            case "slam", "slams", "stun", "stun-slam", "mace" -> SLAM;
            case "spar", "free", "bot", "fight" -> SPAR;
            default -> null;
        };
    }
}
