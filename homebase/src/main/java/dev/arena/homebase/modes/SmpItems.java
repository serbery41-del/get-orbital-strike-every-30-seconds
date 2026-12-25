package dev.arena.homebase.modes;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/** SMP items are vanilla items tagged in their persistent data (no resource pack needed). */
public final class SmpItems {
    private SmpItems() {}
    public static final NamespacedKey KEY = new NamespacedKey("homebase", "smp_item");
    /** Set by Items › SMP item pictures: tag -> item model to draw the item with (null = its own look). */
    public static volatile java.util.function.Function<String, NamespacedKey> pictures;

    public static ItemStack make(Material m, String tag, String name, TextColor colour, String... lore) { return make(m, true, tag, name, colour, lore); }

    /** glint=false gives a plain-looking item (strike rods are never shown as enchanted). */
    public static ItemStack make(Material m, boolean glint, String tag, String name, TextColor colour, String... lore) {
        ItemStack i = new ItemStack(m);
        ItemMeta meta = i.getItemMeta();
        meta.itemName(Component.text(name, colour).decoration(TextDecoration.ITALIC, false));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(Component.text(s, TextColor.color(0xA1A1AA)).decoration(TextDecoration.ITALIC, false));
        meta.lore(l);
        meta.setEnchantmentGlintOverride(glint);
        if (pictures != null) { org.bukkit.NamespacedKey model = pictures.apply(tag); if (model != null) meta.setItemModel(model); }
        meta.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, tag);
        i.setItemMeta(meta);
        return i;
    }

    public static String tag(ItemStack i) {
        if (i == null || i.getType().isAir() || !i.hasItemMeta()) return null;
        return i.getItemMeta().getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
    }

    /** First carried item whose tag starts with prefix, or null. */
    public static String carried(Player p, String prefix) {
        for (ItemStack i : p.getInventory().getContents()) { String t = tag(i); if (t != null && t.startsWith(prefix)) return t; }
        return null;
    }

    public static void consumeOne(Player p, ItemStack held) {
        if (held.getAmount() <= 1) held.setAmount(0); else held.setAmount(held.getAmount() - 1);
    }
}
