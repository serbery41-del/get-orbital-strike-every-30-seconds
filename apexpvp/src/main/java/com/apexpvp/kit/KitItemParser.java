package com.apexpvp.kit;

import com.apexpvp.config.Messages;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;

/**
 * Parses the kits.yml item syntax:
 * {@code <slot> <material>[|fallback] [xN] [enchant:level ...] [potion:type] [name:Some_Name] [unbreakable]}.
 * Slots are 0-35, helmet, chestplate, leggings, boots or offhand. A fallback material is used when the first one
 * does not exist on this server version (e.g. {@code netherite_spear|trident}).
 */
public final class KitItemParser {
    private KitItemParser() {}

    public record Parsed(int slot, ItemStack item) {}

    public static int slot(String token) {
        return switch (token.toLowerCase(Locale.ROOT)) {
            case "helmet", "head" -> Kit.HELMET;
            case "chestplate", "chest" -> Kit.CHEST;
            case "leggings", "legs" -> Kit.LEGS;
            case "boots", "feet" -> Kit.BOOTS;
            case "offhand" -> Kit.OFFHAND;
            default -> {
                int s = Integer.parseInt(token);
                if (s < 0 || s > 35) throw new IllegalArgumentException("slot " + s + " out of range 0-35");
                yield s;
            }
        };
    }

    public static Material material(String spec) {
        for (String alt : spec.split("\\|")) {
            Material m = Material.matchMaterial(alt);
            if (m != null && m.isItem() && !m.isLegacy()) return m;
        }
        return null;
    }

    public static Parsed parse(String line, Consumer<String> warn) {
        String[] t = line.trim().split("\\s+");
        if (t.length < 2) throw new IllegalArgumentException("expected '<slot> <material>' in: " + line);
        int slot = slot(t[0]);
        Material m = material(t[1]);
        if (m == null) throw new IllegalArgumentException("unknown material '" + t[1] + "'");
        ItemStack item = ItemStack.of(m);
        boolean fallback = !t[1].toLowerCase(Locale.ROOT).startsWith(m.getKey().getKey());
        if (fallback) warn.accept("used fallback " + m.getKey().getKey() + " for " + t[1]);
        for (int i = 2; i < t.length; i++) apply(item, t[i], fallback, warn);
        return new Parsed(slot, item);
    }

    public static Enchantment enchantment(String name) {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(NamespacedKey.minecraft(name.toLowerCase(Locale.ROOT)));
    }

    private static void apply(ItemStack item, String token, boolean fallback, Consumer<String> warn) {
        String lower = token.toLowerCase(Locale.ROOT);
        if (lower.startsWith("x") && lower.length() > 1 && lower.substring(1).chars().allMatch(Character::isDigit)) {
            int n = Integer.parseInt(lower.substring(1));
            int max = item.getMaxStackSize();
            if (n > max) { warn.accept(item.getType().getKey().getKey() + " x" + n + " exceeds the stack size " + max + "; clamped"); n = max; }
            item.setAmount(Math.max(1, n));
            return;
        }
        if (lower.equals("unbreakable")) { item.editMeta(meta -> meta.setUnbreakable(true)); return; }
        int colon = token.indexOf(':');
        if (colon <= 0) { warn.accept("ignored token '" + token + "'"); return; }
        String key = lower.substring(0, colon), value = token.substring(colon + 1);
        switch (key) {
            case "potion" -> {
                PotionType type;
                try { type = PotionType.valueOf(value.toUpperCase(Locale.ROOT)); }
                catch (IllegalArgumentException e) { warn.accept("unknown potion '" + value + "'"); return; }
                if (!(item.getItemMeta() instanceof PotionMeta)) { warn.accept("potion: on a non-potion item"); return; }
                item.editMeta(PotionMeta.class, meta -> meta.setBasePotionType(type));
            }
            case "name" -> item.editMeta(meta -> meta.displayName(Messages.mm(value.replace('_', ' ')).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)));
            default -> {
                Enchantment e = enchantment(key);
                if (e == null) { warn.accept("unknown enchantment '" + key + "'"); return; }
                // A fallback item (spear -> trident) silently drops enchantments that only fit the original.
                if (fallback && !e.canEnchantItem(item)) return;
                int level;
                try { level = Integer.parseInt(value); } catch (NumberFormatException ex) { warn.accept("bad level in '" + token + "'"); return; }
                item.addUnsafeEnchantment(e, level);
            }
        }
    }

    /** {@code speed:1:infinite} or {@code fire_resistance:0:600} (amplifier is 0-based, duration in ticks). */
    public static PotionEffect effect(String spec) {
        String[] p = spec.split(":");
        PotionEffectType type = Registry.MOB_EFFECT.get(NamespacedKey.minecraft(p[0].toLowerCase(Locale.ROOT)));
        if (type == null) throw new IllegalArgumentException("unknown effect '" + p[0] + "'");
        int amp = p.length > 1 ? Integer.parseInt(p[1]) : 0;
        int dur = p.length > 2 && !p[2].equalsIgnoreCase("infinite") ? Integer.parseInt(p[2]) : PotionEffect.INFINITE_DURATION;
        return new PotionEffect(type, dur, amp, false, false, true);
    }
}
