package dev.arena.homebase.modes;

import java.util.*;

/**
 * Orbital strike layouts (pure maths, unit-tested). The nuke copies the look of Wemmbu's orbital strike cannon:
 * one TNT in the middle and up to ten rings at radii 6, 11, 16 ... 51 (5-block gaps), each ring holding TNT in
 * proportion to its radius, with a little angular and radial scatter so the rings look hand-built. All charges are
 * fired from one point high above the target in the same tick, spread into the rings as they fall, and blow up together.
 */
public final class Strike {
    private Strike() {}
    public static final int DROP = 120, RINGS = 10, FIRST = 6, GAP = 5;

    /** One charge: offset from the target and the small outward drift it gets while falling. */
    public record Charge(double dx, double dz, double vx, double vz, int ring) {}

    public static int rings(int cap) { return Math.max(1, Math.min(RINGS, cap / 12)); }

    public static List<Charge> nuke(int cap, long seed) {
        Random r = new Random(seed);
        List<Charge> out = new ArrayList<>();
        if (cap <= 0) return out;
        out.add(new Charge(0, 0, 0, 0, 0));
        int rings = rings(cap);
        double weight = 0;
        for (int k = 0; k < rings; k++) weight += FIRST + GAP * k;
        int left = cap - 1;
        for (int k = 0; k < rings && left > 0; k++) {
            double radius = FIRST + GAP * k;
            int count = (int) Math.max(4, Math.round((cap - 1) * radius / weight));
            if (k == rings - 1) count = Math.max(count, left);
            count = Math.min(count, left);
            double step = 2 * Math.PI / count, start = r.nextDouble() * step;
            for (int n = 0; n < count; n++) {
                double ang = start + n * step + (r.nextDouble() - 0.5) * step * 0.8;
                double rad = radius + (r.nextDouble() - 0.5) * 1.6;
                double cx = Math.cos(ang), cz = Math.sin(ang);
                double drift = 0.012 + 0.05 * (k + 1) / RINGS;
                out.add(new Charge(cx * rad, cz * rad, cx * drift, cz * drift, k + 1));
            }
            left -= count;
        }
        return out;
    }

    /** Ticks primed TNT needs to fall this far (vanilla: gravity 0.04, then drag 0.98, each tick). */
    public static int fallTicks(double height) {
        double v = 0, fallen = 0;
        int t = 0;
        while (fallen < height) { v += 0.04; fallen += v; v *= 0.98; t++; }
        return t;
    }

    /** Sideways launch speed that carries TNT `distance` blocks in `ticks`, so charges fired from one point open into rings. */
    public static double launchSpeed(double distance, int ticks) { return distance * 0.02 / (1 - Math.pow(0.98, ticks)); }

    /** Heights for the stab column: one TNT every 2 blocks from the target down, at most max charges. */
    public static List<Integer> stab(int topY, int minY, int max) {
        List<Integer> ys = new ArrayList<>();
        for (int y = topY; y > minY && ys.size() < max; y -= 2) ys.add(y);
        return ys;
    }
}
