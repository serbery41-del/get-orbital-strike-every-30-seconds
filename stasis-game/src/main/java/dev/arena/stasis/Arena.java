package dev.arena.stasis;

import java.util.List;
import java.util.Random;

/** Square play area: pure math, no Bukkit types, so it can be unit tested. */
public record Arena(int centerX, int centerZ, int size, int margin) {
    public Arena {
        if (size < 16) throw new IllegalArgumentException("size must be at least 16");
        if (margin < 0 || margin * 2 >= size) throw new IllegalArgumentException("margin must be between 0 and size/2");
    }

    /** Smallest block X fully inside the border (the border edge is at centerX - size/2). */
    public int minX() { return (int) Math.ceil(centerX - size / 2.0); }
    public int maxX() { return (int) Math.floor(centerX + size / 2.0) - 1; }
    public int minZ() { return (int) Math.ceil(centerZ - size / 2.0); }
    public int maxZ() { return (int) Math.floor(centerZ + size / 2.0) - 1; }

    /** Border center used for the vanilla world border; with an even size exactly {@code size} block columns fit inside. */
    public double borderCenterX() { return centerX; }
    public double borderCenterZ() { return centerZ; }

    public boolean contains(int x, int z) {
        return x >= minX() && x <= maxX() && z >= minZ() && z <= maxZ();
    }

    public boolean containsWithMargin(int x, int z) {
        return x >= minX() + margin && x <= maxX() - margin && z >= minZ() + margin && z <= maxZ() - margin;
    }

    /** Random block column at least {@code margin} blocks away from the border. */
    public int[] randomColumn(Random random) {
        int lowX = minX() + margin, highX = maxX() - margin;
        int lowZ = minZ() + margin, highZ = maxZ() - margin;
        return new int[]{lowX + random.nextInt(highX - lowX + 1), lowZ + random.nextInt(highZ - lowZ + 1)};
    }

    /** True if (x,z) is at least {@code minDistance} blocks (horizontal) from every point in {@code taken}. */
    public static boolean farEnough(List<int[]> taken, int x, int z, double minDistance) {
        double min2 = minDistance * minDistance;
        for (int[] p : taken) {
            double dx = p[0] - x, dz = p[1] - z;
            if (dx * dx + dz * dz < min2) return false;
        }
        return true;
    }

    /** "5 minutes", "1 minute", "45 seconds". */
    public static String describeSeconds(int seconds) {
        if (seconds % 60 == 0 && seconds >= 60) return (seconds / 60) + (seconds == 60 ? " minute" : " minutes");
        return seconds + " seconds";
    }
}
