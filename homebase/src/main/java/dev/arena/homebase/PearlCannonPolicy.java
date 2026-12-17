package dev.arena.homebase;

/** Pure policy shared by the listener and regression tests. */
public final class PearlCannonPolicy {
    private PearlCannonPolicy(){}
    public static boolean blockExplosionBoost(boolean combatEnabled,boolean allowed,boolean enderPearl,boolean explosion){
        return combatEnabled&&!allowed&&enderPearl&&explosion;
    }
    public static boolean rejectVelocity(boolean combatEnabled,boolean allowed,double x,double y,double z,double cap){
        if(!combatEnabled||allowed)return false;
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z))return true;
        return x*x+y*y+z*z>cap*cap;
    }
}
