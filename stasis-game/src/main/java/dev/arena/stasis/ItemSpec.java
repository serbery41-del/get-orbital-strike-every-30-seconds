package dev.arena.stasis;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Text item format used in config.yml, for example
 * {@code "BOW 1 power:2"}, {@code "SPLASH_POTION 2 potion:strong_healing"}, {@code "ARROW 24"}.
 * Parsing is pure so it can be unit tested; turning a spec into an ItemStack happens in {@link Kits}.
 */
public record ItemSpec(String material, int amount, Map<String, Integer> enchantments, String potion) {
    public static ItemSpec parse(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("empty item spec");
        String[] parts = text.trim().split("\\s+");
        String material = parts[0].toUpperCase(Locale.ROOT);
        if (!material.matches("[A-Z0-9_]+")) throw new IllegalArgumentException("bad material: " + parts[0]);
        int amount = 1;
        int index = 1;
        if (parts.length > 1 && parts[1].matches("\\d+")) {
            amount = Integer.parseInt(parts[1]);
            index = 2;
        }
        if (amount < 1 || amount > 64) throw new IllegalArgumentException("amount must be 1-64: " + text);
        Map<String, Integer> enchants = new LinkedHashMap<>();
        String potion = null;
        for (int i = index; i < parts.length; i++) {
            String[] kv = parts[i].split(":", 2);
            if (kv.length != 2 || kv[0].isEmpty() || kv[1].isEmpty()) throw new IllegalArgumentException("expected key:value in " + text);
            String key = kv[0].toLowerCase(Locale.ROOT);
            if (key.equals("potion")) {
                potion = kv[1].toLowerCase(Locale.ROOT);
            } else {
                if (!kv[1].matches("\\d+")) throw new IllegalArgumentException("enchant level must be a number: " + parts[i]);
                int level = Integer.parseInt(kv[1]);
                if (level < 1 || level > 255) throw new IllegalArgumentException("enchant level out of range: " + parts[i]);
                enchants.put(key, level);
            }
        }
        return new ItemSpec(material, amount, Collections.unmodifiableMap(enchants), potion);
    }

    /** Inverse of {@link #parse}: {@code parse(spec.format())} equals {@code spec}. Used to save rewards to disk. */
    public String format() {
        StringBuilder sb = new StringBuilder(material).append(' ').append(amount);
        enchantments.forEach((k, v) -> sb.append(' ').append(k).append(':').append(v));
        if (potion != null) sb.append(" potion:").append(potion);
        return sb.toString();
    }

    /** Human readable, e.g. "16x Diamond", "1x Netherite Sword", "3x Splash Potion (Strong Healing)". */
    public String displayName() {
        String name = pretty(material);
        if (potion != null) name += " (" + pretty(potion) + ")";
        return amount + "x " + name;
    }

    /** e.g. "Sharpness V, Unbreaking III" or "" when there are no enchantments. */
    public String enchantSummary() {
        StringBuilder sb = new StringBuilder();
        enchantments.forEach((k, v) -> {
            if (sb.length() > 0) sb.append(", ");
            sb.append(pretty(k)).append(' ').append(roman(v));
        });
        return sb.toString();
    }

    static String pretty(String id) {
        StringBuilder sb = new StringBuilder();
        for (String w : id.toLowerCase(Locale.ROOT).split("_")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    static String roman(int n) {
        String[] r = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n >= 0 && n < r.length ? r[n] : String.valueOf(n);
    }
}
