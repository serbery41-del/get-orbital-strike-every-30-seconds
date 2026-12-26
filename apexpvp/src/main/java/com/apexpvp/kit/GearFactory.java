package com.apexpvp.kit;

import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;

/**
 * Builds armour from a kit's {@code gear:} block and enforces the gear rule (spec section 6): every kit that carries a
 * mace or end crystals wears maxed netherite (Protection IV, Unbreaking III, Mending); explosive kits swap the
 * leggings to Blast Protection IV (the modern blast meta: leggings Blast IV, everything else Protection IV, so
 * boots keep melee/pearl protection on top of Feather Falling IV); mace, crystal, cart and hybrid kits get
 * Feather Falling IV boots.
 */
public final class GearFactory {
    private GearFactory() {}

    public record Gear(String material, int protection, int unbreaking, boolean mending, boolean blastLeggings, boolean blastBoots, int featherFalling,
                       int aquaAffinity, int respiration, int swiftSneak, int depthStrider) {
        public static Gear none() { return new Gear("NONE", 0, 0, false, false, false, 0, 0, 0, 0, 0); }
    }

    private enum Piece { HELMET, CHEST, LEGS, BOOTS }

    public static Gear read(ConfigurationSection s) {
        if (s == null) return Gear.none();
        return new Gear(s.getString("material", "NONE").toUpperCase(Locale.ROOT), s.getInt("protection", 0), s.getInt("unbreaking", 0),
            s.getBoolean("mending", false), s.getBoolean("blast-leggings", false), s.getBoolean("blast-boots", false), s.getInt("feather-falling", 0),
            s.getInt("aqua-affinity", 0), s.getInt("respiration", 0), s.getInt("swift-sneak", 0), s.getInt("depth-strider", 0));
    }

    /** Returns the gear after applying section 6, so a mistyped kits.yml cannot ship under-geared mace/crystal kits. */
    public static Gear enforce(Gear g, KitCategory category, boolean hasMace, boolean hasCrystal, boolean hasCart, boolean hasAnchor) {
        boolean maxed = hasMace || hasCrystal;
        boolean explosive = category == KitCategory.EXPLOSIVE || hasCrystal || hasCart || hasAnchor;
        boolean feather = hasMace || hasCrystal || hasCart || category == KitCategory.HYBRID;
        String material = maxed ? "NETHERITE" : g.material();
        int prot = maxed ? 4 : g.protection();
        int unb = maxed ? 3 : g.unbreaking();
        boolean mend = maxed || g.mending();
        boolean blast = g.blastLeggings() || (explosive && !"NONE".equals(material));
        // Blast boots are NOT forced any more: the modern meta is Blast IV leggings with Protection IV
        // boots (Protection still helps against swords/pearls/anchors), so boots follow the kit's own declaration.
        boolean blastBoots = g.blastBoots();
        int ff = feather && !"NONE".equals(material) ? 4 : g.featherFalling();
        return new Gear(material, prot, unb, mend, blast, blastBoots, ff, g.aquaAffinity(), g.respiration(), g.swiftSneak(), g.depthStrider());
    }

    public static void apply(Gear g, ItemStack[] contents) {
        if ("NONE".equals(g.material())) return;
        String prefix = g.material().toLowerCase(Locale.ROOT);
        contents[Kit.HELMET] = piece(prefix + "_helmet", g, false, Piece.HELMET);
        // Elytra kits (elytra-mace, elytra-pot) declare the elytra on their chestplate item
        // line; preserve it instead of overwriting with the gear chestplate.
        if (contents[Kit.CHEST] == null || contents[Kit.CHEST].getType() != Material.ELYTRA) {
            contents[Kit.CHEST] = piece(prefix + "_chestplate", g, false, Piece.CHEST);
        }
        contents[Kit.LEGS] = piece(prefix + "_leggings", g, g.blastLeggings(), Piece.LEGS);
        contents[Kit.BOOTS] = piece(prefix + "_boots", g, g.blastBoots(), Piece.BOOTS);
    }

    private static void add(ItemStack i, String enchantment, int level) {
        if (level <= 0) return;
        Enchantment e = KitItemParser.enchantment(enchantment);
        if (e != null) i.addUnsafeEnchantment(e, level);
    }

    private static ItemStack piece(String name, Gear g, boolean blast, Piece kind) {
        Material m = Material.matchMaterial(name);
        if (m == null) throw new IllegalArgumentException("unknown armour material " + name);
        ItemStack i = ItemStack.of(m);
        Enchantment protection = KitItemParser.enchantment(blast ? "blast_protection" : "protection");
        int prot = blast ? Math.max(4, g.protection()) : g.protection();
        if (prot > 0 && protection != null) i.addUnsafeEnchantment(protection, prot);
        if (g.unbreaking() > 0) i.addUnsafeEnchantment(KitItemParser.enchantment("unbreaking"), g.unbreaking());
        if (g.mending()) i.addUnsafeEnchantment(KitItemParser.enchantment("mending"), 1);
        if (kind == Piece.BOOTS && g.featherFalling() > 0) i.addUnsafeEnchantment(KitItemParser.enchantment("feather_falling"), g.featherFalling());
        if (kind == Piece.HELMET) {
            add(i, "aqua_affinity", g.aquaAffinity());
            add(i, "respiration", g.respiration());
        } else if (kind == Piece.LEGS) {
            add(i, "swift_sneak", g.swiftSneak());
        } else if (kind == Piece.BOOTS) {
            add(i, "depth_strider", g.depthStrider());
        }
        return i;
    }
}
