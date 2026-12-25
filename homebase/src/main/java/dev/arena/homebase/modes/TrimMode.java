package dev.arena.homebase.modes;

import java.util.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.potion.PotionEffectType;

/** Trim SMP (original Homebase design): each armour trim pattern grants a perk; four of the same pattern upgrades it. */
public final class TrimMode extends Mode {
    static final Map<TrimPattern, PotionEffectType> PERKS = new LinkedHashMap<>();
    static {
        PERKS.put(TrimPattern.SENTRY, PotionEffectType.RESISTANCE); PERKS.put(TrimPattern.DUNE, PotionEffectType.HASTE);
        PERKS.put(TrimPattern.COAST, PotionEffectType.WATER_BREATHING); PERKS.put(TrimPattern.WILD, PotionEffectType.JUMP_BOOST);
        PERKS.put(TrimPattern.WARD, PotionEffectType.ABSORPTION); PERKS.put(TrimPattern.EYE, PotionEffectType.NIGHT_VISION);
        PERKS.put(TrimPattern.VEX, PotionEffectType.SPEED); PERKS.put(TrimPattern.TIDE, PotionEffectType.DOLPHINS_GRACE);
        PERKS.put(TrimPattern.SNOUT, PotionEffectType.FIRE_RESISTANCE); PERKS.put(TrimPattern.RIB, PotionEffectType.FIRE_RESISTANCE);
        PERKS.put(TrimPattern.SPIRE, PotionEffectType.SLOW_FALLING); PERKS.put(TrimPattern.WAYFINDER, PotionEffectType.LUCK);
        PERKS.put(TrimPattern.SHAPER, PotionEffectType.HASTE); PERKS.put(TrimPattern.SILENCE, PotionEffectType.INVISIBILITY);
        PERKS.put(TrimPattern.RAISER, PotionEffectType.HERO_OF_THE_VILLAGE); PERKS.put(TrimPattern.HOST, PotionEffectType.SATURATION);
        PERKS.put(TrimPattern.FLOW, PotionEffectType.SPEED); PERKS.put(TrimPattern.BOLT, PotionEffectType.STRENGTH);
    }
    /** Effects that are too strong at level II: full sets of these stay level I. */
    static final Set<PotionEffectType> CAP_ONE = Set.of(PotionEffectType.STRENGTH, PotionEffectType.RESISTANCE, PotionEffectType.INVISIBILITY, PotionEffectType.SATURATION);

    public static Map<TrimPattern, Integer> worn(Player p) {
        Map<TrimPattern, Integer> m = new HashMap<>();
        for (ItemStack i : p.getInventory().getArmorContents())
            if (i != null && i.getItemMeta() instanceof ArmorMeta am && am.hasTrim()) m.merge(am.getTrim().getPattern(), 1, Integer::sum);
        return m;
    }

    @Override public void effects(Player p, Effects sink) {
        worn(p).forEach((pat, n) -> {
            PotionEffectType t = PERKS.get(pat);
            if (t == null) return;
            // SILENCE invisibility and HOST saturation only at a full set.
            if ((pat == TrimPattern.SILENCE || pat == TrimPattern.HOST) && n < 4) return;
            sink.want(t, n >= 4 && b("full_set") && !CAP_ONE.contains(t) ? 1 : 0);
        });
    }
    @Override public double damage(Player a) { Integer n = worn(a).get(TrimPattern.BOLT); return n != null && n >= 2 ? 1.04 : 1.0; }
    @Override public List<String> state(Player p) {
        Map<TrimPattern, Integer> w = worn(p);
        if (w.isEmpty()) return List.of("Trims: none worn");
        List<String> l = new ArrayList<>();
        w.forEach((pat, n) -> l.add("Trim " + name(pat) + " ×" + n));
        return l;
    }
    static String name(TrimPattern t) { String k = t.getKey().getKey(); return Character.toUpperCase(k.charAt(0)) + k.substring(1); }
    @Override public String rules() {
        return "Trim: each trimmed armour piece gives its pattern's perk (Sentry resistance, Dune and Shaper haste, Coast water breathing, Wild jump boost, Ward absorption, Eye night vision, Vex and Flow speed, Tide dolphin's grace, Snout and Rib fire resistance, Spire slow falling, Wayfinder luck, Raiser hero of the village, Bolt strength). "
            + "Silence (invisibility) and Host (saturation) need a full set." + (b("full_set") ? " Four pieces of one pattern upgrade most perks to level II." : "");
    }
}
