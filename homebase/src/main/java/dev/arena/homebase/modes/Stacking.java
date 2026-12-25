package dev.arena.homebase.modes;

import java.util.*;

/** Pure stacking math (unit tested). */
public final class Stacking {
    private Stacking() {}

    /** Multiplies contributions then clamps to [1/cap, cap]. */
    public static double damage(Collection<Double> parts, double cap) {
        double m = 1.0;
        for (double d : parts) m *= d;
        return Math.max(1.0 / cap, Math.min(cap, m));
    }

    /** Same effect from several modes: take the strongest, never add, then clamp. */
    public static int effect(Collection<Integer> amplifiers, int maxLevel) {
        int best = -1;
        for (int a : amplifiers) best = Math.max(best, a);
        return Math.min(best, maxLevel - 1);
    }

    /** Snowball guard: no rewards for re-killing the same victim too soon, or for killing someone far weaker. */
    public static boolean rewarded(boolean guard, double killerPower, double victimPower, double gap, long msSinceLastSameKill, long cooldownMs) {
        if (!guard) return true;
        if (msSinceLastSameKill >= 0 && msSinceLastSameKill < cooldownMs) return false;
        return killerPower - victimPower < gap;
    }

    /** Standard Elo update; returns {newWinner, newLoser}. */
    public static int[] elo(int winner, int loser, int k) {
        double expected = 1.0 / (1.0 + Math.pow(10, (loser - winner) / 400.0));
        int delta = (int) Math.round(k * (1 - expected));
        delta = Math.max(1, delta);
        return new int[]{winner + delta, Math.max(0, loser - delta)};
    }

    /** Index of the active season for rotation. */
    public static int season(long epochDay, int weeks, int seasons) {
        if (seasons <= 0) return -1;
        long len = Math.max(1, weeks) * 7L;
        return (int) Math.floorMod(epochDay / len, (long) seasons);
    }

    /** Health: base 20 + every contribution, clamped to [2, maxHearts*2]. */
    public static double maxHealth(Collection<Double> parts, int maxHearts) {
        double h = 20;
        for (double d : parts) h += d;
        return Math.max(2, Math.min(maxHearts * 2.0, h));
    }

    /** Human list of the rules currently in force for a set of modes (shown on mode pages and in the docs). */
    public static List<String> notes(Set<String> modes, String healthOwner, int maxDamagePercent, boolean guard) {
        List<String> out = new ArrayList<>();
        int dmg = 0;
        for (String m : List.of("strength", "bliss", "infuse", "trim")) if (modes.contains(m)) dmg++;
        if (dmg >= 2) out.add("Damage boosts multiply but are capped at " + maxDamagePercent + "%.");
        if (modes.size() >= 2) out.add("Same effect from several modes: strongest wins, levels never add.");
        if (modes.contains("lifesteal") && (modes.contains("level") || modes.contains("bliss") || modes.contains("trim")))
            out.add(healthOwner.equals("lifesteal") ? "Lifesteal owns hearts: other modes' bonus hearts are off." : "Bonus hearts add on top of Lifesteal, up to the heart cap.");
        if (modes.contains("lifesteal") && modes.contains("bliss") && modes.contains("unstable"))
            out.add("Lifesteal + Bliss + Unstable snowball fast: " + (guard ? "snowball guard is ON." : "turn the snowball guard ON."));
        if (modes.contains("ranked") && modes.size() > 1) out.add("Ranked Elo always updates, even when the snowball guard blocks other rewards.");
        if (modes.contains("bliss") && modes.contains("infuse")) out.add("Bliss gems and Infuse infusions both work while carried; one of each per player.");
        if (modes.contains("glitch") && modes.contains("unstable")) out.add("Glitch phase-teleports are short and never leave the world border, so they can't skip orbital strikes.");
        if (out.isEmpty()) out.add("No conflicts: this mode runs on its own.");
        return out;
    }
}
