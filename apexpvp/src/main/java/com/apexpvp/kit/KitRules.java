package com.apexpvp.kit;

import org.bukkit.configuration.ConfigurationSection;

/** Behaviour switches for a kit. */
public record KitRules(boolean build, boolean naturalRegen, boolean hunger, boolean fallDamage, int boxingHits, boolean sumo,
                       boolean voidDeath, boolean fastCrystal, int maxBuildHeight, boolean blockExplosions, boolean noDamage,
                       int pearlCooldownTicks, int maceCooldownTicks) {

    public static KitRules read(ConfigurationSection s) {
        if (s == null) return new KitRules(false, true, false, true, 0, false, false, true, 24, false, false, -1, -1);
        return new KitRules(
            s.getBoolean("build", false),
            s.getBoolean("natural-regen", true),
            s.getBoolean("hunger", false),
            s.getBoolean("fall-damage", true),
            Math.max(0, s.getInt("boxing-hits", 0)),
            s.getBoolean("sumo", false),
            s.getBoolean("void-death", false),
            s.getBoolean("fast-crystal", true),
            s.getInt("max-build-height", 24),
            s.getBoolean("block-explosions", s.getBoolean("build", false)),
            s.getBoolean("no-damage", false),
            s.getInt("pearl-cooldown-ticks", -1),
            s.getInt("mace-cooldown-ticks", -1));
    }

    public boolean boxing() { return boxingHits > 0; }
}
