package com.apexpvp.schematic;

/** Finds standable spots in a grid: solid block below, two non-solid blocks for the body. */
public final class SpawnFinder {
    private SpawnFinder() {}

    public static boolean[] solidMask(BlockGrid g) {
        boolean[] solidPalette = new boolean[g.palette.size()];
        for (int i = 0; i < solidPalette.length; i++) solidPalette[i] = BlockCategory.isSolid(g.palette.get(i));
        boolean[] m = new boolean[(int) g.volume()];
        for (int i = 0; i < g.pos.length; i++) if (solidPalette[g.pal[i]]) m[g.pos[i]] = true;
        return m;
    }

    private static boolean solid(BlockGrid g, boolean[] m, int x, int y, int z) {
        if (x < 0 || z < 0 || x >= g.sizeX || z >= g.sizeZ || y < 0 || y >= g.sizeY) return false;
        return m[g.pack(x, y, z)];
    }

    /** Highest feet y in a column that is standable (y may equal sizeY: standing on the top layer), or -1. */
    public static int standableY(BlockGrid g, boolean[] m, int x, int z) {
        for (int y = g.sizeY; y >= 1; y--)
            if (solid(g, m, x, y - 1, z) && !solid(g, m, x, y, z) && !solid(g, m, x, y + 1, z)) return y;
        return -1;
    }

    /** Two spawns facing each other along the longest axis, at {@code fraction} and {@code 1-fraction}. */
    public static int[][] spawns(BlockGrid g, double fraction) {
        if (g.spawns != null && g.spawns.length >= 2) return g.spawns;
        boolean[] m = solidMask(g);
        boolean alongX = g.sizeX >= g.sizeZ;
        int len = alongX ? g.sizeX : g.sizeZ, mid = (alongX ? g.sizeZ : g.sizeX) / 2;
        int a = (int) Math.round((len - 1) * fraction), b = len - 1 - a;
        int[] s1 = near(g, m, alongX ? a : mid, alongX ? mid : a), s2 = near(g, m, alongX ? b : mid, alongX ? mid : b);
        if (s1 == null || s2 == null) {
            int top = g.sizeY;
            s1 = new int[]{alongX ? a : mid, top, alongX ? mid : a};
            s2 = new int[]{alongX ? b : mid, top, alongX ? mid : b};
        }
        return new int[][]{s1, s2};
    }

    private static int[] near(BlockGrid g, boolean[] m, int cx, int cz) {
        for (int r = 0; r <= 10; r++)
            for (int dx = -r; dx <= r; dx++)
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = cx + dx, z = cz + dz;
                    if (x < 0 || z < 0 || x >= g.sizeX || z >= g.sizeZ) continue;
                    int y = standableY(g, m, x, z);
                    if (y > 0) return new int[]{x, y, z};
                }
        return null;
    }
}
