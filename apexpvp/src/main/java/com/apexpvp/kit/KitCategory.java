package com.apexpvp.kit;

import java.util.Locale;
import org.bukkit.Material;

/** The five queue categories (spec section 8). */
public enum KitCategory {
    CLASSIC("Classic", "<yellow>", Material.DIAMOND_SWORD),
    AERIAL("Aerial", "<aqua>", Material.MACE),
    EXPLOSIVE("Explosive", "<light_purple>", Material.END_CRYSTAL),
    POTION_SMP("Potion & SMP", "<red>", Material.SPLASH_POTION),
    HYBRID("Hybrid", "<gold>", Material.NETHERITE_CHESTPLATE);

    public final String pretty, colour;
    public final Material icon;

    KitCategory(String pretty, String colour, Material icon) {
        this.pretty = pretty;
        this.colour = colour;
        this.icon = icon;
    }

    public static KitCategory parse(String s) {
        if (s == null) return null;
        try { return valueOf(s.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_')); } catch (IllegalArgumentException e) { return null; }
    }
}
