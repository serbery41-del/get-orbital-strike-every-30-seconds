package com.voidfarlands;

public final class FarlandsGate {
    public static final long DISTANCE = 12_500_000L;
    private FarlandsGate() {}
    public static boolean far(long x, long z) {
        return x >= DISTANCE || x <= -DISTANCE || z >= DISTANCE || z <= -DISTANCE;
    }
    public static boolean active(boolean required, boolean configured, boolean rule, boolean nether, long x, long z) {
        // requireUnstableGeneration is not a bypass. Both config flags AND the rule are mandatory.
        return required && configured && rule && nether && far(x,z);
    }
}
