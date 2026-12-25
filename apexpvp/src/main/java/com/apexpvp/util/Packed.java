package com.apexpvp.util;

/** Block coordinates packed into a long (26 bits x, 26 bits z, 12 bits y), allocation-free. */
public final class Packed {
    private Packed() {}

    public static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFFL);
    }

    public static int x(long p) { return (int) (p >> 38); }
    public static int y(long p) { return (int) (p << 52 >> 52); }
    public static int z(long p) { return (int) (p << 26 >> 38); }

    public static long slot(int gx, int gz) { return ((long) gx << 32) | (gz & 0xFFFFFFFFL); }
}
