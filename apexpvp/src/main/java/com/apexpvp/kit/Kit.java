package com.apexpvp.kit;

import com.apexpvp.arena.ArenaTag;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

/**
 * A kit definition. {@code contents} has 41 entries: 0-35 main inventory (0-8 hotbar), 36 boots, 37 leggings,
 * 38 chestplate, 39 helmet, 40 offhand. Entries may be null.
 */
public final class Kit {
    public static final int SIZE = 41, BOOTS = 36, LEGS = 37, CHEST = 38, HELMET = 39, OFFHAND = 40;

    public final String id, displayName, description;
    public final KitCategory category;
    public final Material icon;
    public final List<ArenaTag> arenaTags;
    public final boolean ranked;
    public final KitRules rules;
    public final List<PotionEffect> effects;
    private final ItemStack[] contents;
    private final KitManifest manifest;
    public final boolean overridden;

    public Kit(String id, String displayName, String description, KitCategory category, Material icon, List<ArenaTag> arenaTags, boolean ranked,
               KitRules rules, List<PotionEffect> effects, ItemStack[] contents, boolean overridden) {
        if (contents.length != SIZE) throw new IllegalArgumentException("Kit contents must have " + SIZE + " slots");
        this.id = id;
        this.displayName = displayName;
        this.description = description;
        this.category = category;
        this.icon = icon;
        this.arenaTags = List.copyOf(arenaTags);
        this.ranked = ranked;
        this.rules = rules;
        this.effects = List.copyOf(effects);
        this.contents = contents;
        this.overridden = overridden;
        this.manifest = KitManifest.of(contents);
    }

    /** Defensive copy of all 41 slots. */
    public ItemStack[] contents() {
        ItemStack[] c = new ItemStack[SIZE];
        for (int i = 0; i < SIZE; i++) c[i] = contents[i] == null ? null : contents[i].clone();
        return c;
    }

    /** The 37 rearrangeable slots (0-35 + offhand at index 36) used by the kit editor. */
    public ItemStack[] layoutDefault() {
        ItemStack[] l = new ItemStack[37];
        for (int i = 0; i < 36; i++) l[i] = contents[i] == null ? null : contents[i].clone();
        l[36] = contents[OFFHAND] == null ? null : contents[OFFHAND].clone();
        return l;
    }

    public KitManifest manifest() { return manifest; }

    public boolean hasMaterial(Material m) {
        for (ItemStack i : contents) if (i != null && i.getType() == m) return true;
        return false;
    }
}
