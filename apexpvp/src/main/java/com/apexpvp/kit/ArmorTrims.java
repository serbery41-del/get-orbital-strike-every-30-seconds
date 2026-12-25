package com.apexpvp.kit;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;

/**
 * Cosmetic armor trims (Settings → Armor Trims): the chosen trim material + pattern live on the player's
 * settings and are stamped onto every kit armor piece when a round starts (KitLayoutService#apply). Kit
 * definitions are never modified — the trim goes on a clone of each armor piece.
 */
public final class ArmorTrims {
    /** Display order; entries the running version doesn't have are skipped automatically. */
    private static final List<String> MATERIAL_KEYS = List.of(
        "diamond", "netherite", "gold", "iron", "copper", "lapis_lazuli", "lapis", "resin", "emerald", "quartz", "redstone", "amethyst");
    private static final List<String> PATTERN_KEYS = List.of(
        "sentry", "dread", "wild", "coast", "dune", "wayfinder", "tide", "snout", "rib", "eye", "spire",
        "bolt", "raiser", "flow", "silencer", "silence", "vex", "ward", "host", "shaper", "timm");

    private ArmorTrims() {}

    /** Normalises a stored key ("minecraft:Diamond" -> "diamond"); null/blank -> null. */
    public static String clean(String key) {
        if (key == null) return null;
        String k = key.trim().toLowerCase(Locale.ROOT);
        int colon = k.indexOf(':');
        if (colon >= 0) k = k.substring(colon + 1);
        return k.isBlank() ? null : k;
    }

    public static List<TrimMaterial> materials() {
        List<TrimMaterial> out = new ArrayList<>();
        for (String k : MATERIAL_KEYS) {
            TrimMaterial m = material(k);
            if (m != null) out.add(m);
        }
        return out;
    }

    public static List<TrimPattern> patterns() {
        List<TrimPattern> out = new ArrayList<>();
        for (String k : PATTERN_KEYS) {
            TrimPattern p = pattern(k);
            if (p != null) out.add(p);
        }
        return out;
    }

    public static TrimMaterial material(String key) {
        String k = clean(key);
        if (k == null) return null;
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.TRIM_MATERIAL).get(NamespacedKey.minecraft(k));
    }

    public static TrimPattern pattern(String key) {
        String k = clean(key);
        if (k == null) return null;
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.TRIM_PATTERN).get(NamespacedKey.minecraft(k));
    }

    /** The trim to stamp, or null when either half is unset/unknown (vanilla armor). */
    public static ArmorTrim resolve(String materialKey, String patternKey) {
        TrimMaterial m = material(materialKey);
        TrimPattern p = pattern(patternKey);
        return (m == null || p == null) ? null : new ArmorTrim(m, p);
    }

    /** Returns a trimmed clone of the piece (kit templates stay untouched); pieces trims don't fit pass through as clones too. */
    public static ItemStack apply(ItemStack item, ArmorTrim trim) {
        if (item == null || item.isEmpty() || trim == null) return item;
        ItemStack copy = item.clone();
        if (copy.getItemMeta() instanceof ArmorMeta am) {
            am.setTrim(trim);
            copy.setItemMeta(am);
        }
        return copy;
    }

    public static TrimMaterial randomMaterial() {
        List<TrimMaterial> ms = materials();
        return ms.get(ThreadLocalRandom.current().nextInt(ms.size()));
    }

    public static TrimPattern randomPattern() {
        List<TrimPattern> ps = patterns();
        return ps.get(ThreadLocalRandom.current().nextInt(ps.size()));
    }

    public static String keyOf(Keyed value) { return value == null ? null : value.getKey().getKey(); }

    /** "Diamond · Sentry", or "None" when either half is missing. */
    public static String describe(String materialKey, String patternKey) {
        String m = clean(materialKey), p = clean(patternKey);
        return (m == null || p == null) ? "None" : pretty(m) + " · " + pretty(p);
    }

    /** "lapis_lazuli" -> "Lapis Lazuli". */
    public static String pretty(String keyPath) {
        StringBuilder sb = new StringBuilder();
        for (String w : keyPath.split("_")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }
}
