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
import org.bukkit.block.ShulkerBox;
import org.bukkit.inventory.meta.BlockStateMeta;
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
        if (lower.startsWith("box=")) { applyBox(item, token.substring(4), warn); return; }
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

    /**
     * Packed shulker contents. Entry grammar: {@code material[xN][~potionType][*ench:lvl+ench:lvl]}, entries
     * separated by {@code ;} — e.g. {@code box=end_crystalx64;experience_bottlex32;totem_of_undying}.
     */
    private static void applyBox(ItemStack item, String spec, Consumer<String> warn) {
        if (!(item.getItemMeta() instanceof BlockStateMeta)) {
            warn.accept("box= on a non-shulker item");
            return;
        }
        List<ItemStack> subs = new ArrayList<>();
        for (String entry : spec.split(";")) {
            if (entry.isBlank()) continue;
            ItemStack sub = boxItem(entry.trim(), warn);
            if (sub != null) subs.add(sub);
        }
        if (subs.isEmpty()) return;
        // Legacy path: block-entity NBT through BlockStateMeta (older Paper, external readers).
        if (item.getItemMeta() instanceof BlockStateMeta meta && meta.getBlockState() instanceof ShulkerBox box) {
            for (ItemStack sub : subs) {
                var leftover = box.getInventory().addItem(sub.clone());
                if (!leftover.isEmpty()) warn.accept("shulker full; " + leftover.size() + " stack(s) did not fit");
            }
            meta.setBlockState(box);
            item.setItemMeta(meta);
        }
        // Modern path: since 1.21.4 shulker contents live in the CONTAINER data component.
        // The BlockStateMeta bridge alone silently yields empty shulkers when placed, so the
        // component is authoritative. Applied last: setItemMeta above would wipe components.
        try {
            var builder = io.papermc.paper.datacomponent.item.ItemContainerContents.containerContents();
            for (ItemStack sub : subs) builder.add(sub.clone());
            item.setData(io.papermc.paper.datacomponent.DataComponentTypes.CONTAINER, builder.build());
        } catch (RuntimeException e) {
            warn.accept("could not set shulker container component: " + e.getMessage());
        }
    }

    private static ItemStack boxItem(String entry, Consumer<String> warn) {
        String[] fields = entry.split("\\*");
        String matPart = fields[0];
        String potionType = null;
        int tilde = matPart.indexOf('~');
        if (tilde >= 0) { potionType = matPart.substring(tilde + 1); matPart = matPart.substring(0, tilde); }
        int amount = 1;
        int xi = matPart.lastIndexOf('x');
        if (xi > 0) {
            String tail = matPart.substring(xi + 1);
            if (!tail.isEmpty() && tail.chars().allMatch(Character::isDigit)) {
                amount = Integer.parseInt(tail);
                matPart = matPart.substring(0, xi);
            }
        }
        Material m = material(matPart);
        if (m == null) { warn.accept("box=: unknown material '" + matPart + "'"); return null; }
        ItemStack sub = ItemStack.of(m);
        if (amount > sub.getMaxStackSize()) {
            warn.accept("box=: " + m.getKey().getKey() + " x" + amount + " exceeds stack size; clamped");
            amount = sub.getMaxStackSize();
        }
        sub.setAmount(Math.max(1, amount));
        if (potionType != null) {
            try {
                PotionType type = PotionType.valueOf(potionType.toUpperCase(Locale.ROOT));
                if (sub.getItemMeta() instanceof PotionMeta pm) { pm.setBasePotionType(type); sub.setItemMeta(pm); }
                else warn.accept("box=: potion type on a non-potion item");
            } catch (IllegalArgumentException e) { warn.accept("box=: unknown potion '" + potionType + "'"); }
        }
        if (fields.length > 1) {
            for (String ench : fields[1].split("\\+")) {
                int colon = ench.indexOf(':');
                if (colon <= 0) { warn.accept("box=: bad enchant '" + ench + "'"); continue; }
                Enchantment e = enchantment(ench.substring(0, colon));
                if (e == null) { warn.accept("box=: unknown enchantment '" + ench.substring(0, colon) + "'"); continue; }
                try { sub.addUnsafeEnchantment(e, Integer.parseInt(ench.substring(colon + 1))); }
                catch (NumberFormatException ex) { warn.accept("box=: bad enchant level in '" + ench + "'"); }
            }
        }
        return sub;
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
