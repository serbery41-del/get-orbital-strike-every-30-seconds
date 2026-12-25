package com.voidfarlands;

/** Elapsed server ticks are 1-based. Only two hits, separated by the configured interval. */
public final class VoidHitSchedule {
    private VoidHitSchedule() {}
    public static boolean shouldHit(int elapsed,int interval) {
        return elapsed==1 || elapsed==1+interval;
    }
}
