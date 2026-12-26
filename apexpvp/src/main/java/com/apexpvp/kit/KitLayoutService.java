package com.apexpvp.kit;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import java.util.Base64;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;

/**
 * Personal kit layouts (spec section 7): 36 slots plus offhand, validated against the kit manifest, stored in the
 * {@code kit_layouts} table (preset 0 = active, 1-3 = presets) and applied at the start of every round.
 */
public final class KitLayoutService {
    public static final int PRESETS = 3;
    private final ApexPvP plugin;

    public KitLayoutService(ApexPvP plugin) { this.plugin = plugin; }

    public static String encode(ItemStack[] layout) { return Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(layout)); }

    public static ItemStack[] decode(String raw) {
        ItemStack[] items = ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(raw));
        for (int i = 0; i < items.length; i++) if (items[i] != null && items[i].isEmpty()) items[i] = null;
        return items;
    }

    /** Raw layout or null for a preset slot. */
    public ItemStack[] stored(ApexPlayer ap, Kit kit, int preset) {
        String raw = ap.profile().layouts.get(kit.id + ":" + preset);
        if (raw == null) return null;
        try {
            ItemStack[] l = decode(raw);
            return kit.manifest().validate(l) == null ? l : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    public boolean hasPreset(ApexPlayer ap, Kit kit, int preset) { return ap.profile().layouts.containsKey(kit.id + ":" + preset); }

    /** The layout to use this round: the saved one if it still matches the kit, otherwise the default. */
    public ItemStack[] active(ApexPlayer ap, Kit kit) {
        String raw = ap.profile().layouts.get(kit.id + ":0");
        if (raw == null) return kit.layoutDefault();
        try {
            ItemStack[] l = decode(raw);
            if (kit.manifest().validate(l) == null) return l;
        } catch (RuntimeException ignored) {
            // fall through to the default
        }
        ap.profile().layouts.remove(kit.id + ":0");
        plugin.storage().saveLayout(ap.uuid(), kit.id, 0, null);
        Player p = ap.player();
        if (p != null) plugin.messages().send(p, "kit.layout-outdated", com.apexpvp.config.Messages.p("kit", kit.id));
        return kit.layoutDefault();
    }

    /** Validates and saves; returns null on success or the rejection reason. */
    public String save(ApexPlayer ap, Kit kit, int preset, ItemStack[] layout37) {
        String problem = kit.manifest().validate(layout37);
        if (problem != null) return problem;
        String raw = encode(layout37);
        ap.profile().layouts.put(kit.id + ":" + preset, raw);
        plugin.storage().saveLayout(ap.uuid(), kit.id, preset, raw);
        return null;
    }

    public void reset(ApexPlayer ap, Kit kit) {
        ap.profile().layouts.remove(kit.id + ":0");
        plugin.storage().saveLayout(ap.uuid(), kit.id, 0, null);
    }

    /** Copies a preset into the active slot. Returns false if the preset is empty or outdated. */
    public boolean loadPreset(ApexPlayer ap, Kit kit, int preset) {
        ItemStack[] l = stored(ap, kit, preset);
        if (l == null) return false;
        return save(ap, kit, 0, l) == null;
    }

    /** Gives the kit with the player's layout; armour always comes from the kit definition. */
    public void apply(Player p, ApexPlayer ap, Kit kit) {
        ItemStack[] layout = active(ap, kit);
        ItemStack[] full = kit.contents();
        PlayerInventory inv = p.getInventory();
        inv.clear();
        ItemStack[] storage = new ItemStack[36];
        System.arraycopy(layout, 0, storage, 0, 36);
        inv.setStorageContents(storage);
        ItemStack[] armor = {full[Kit.BOOTS], full[Kit.LEGS], full[Kit.CHEST], full[Kit.HELMET]};
        ArmorTrim trim = ArmorTrims.resolve(ap.settings().trimMaterial, ap.settings().trimPattern);
        if (trim != null) for (int i = 0; i < armor.length; i++) armor[i] = ArmorTrims.apply(armor[i], trim);
        inv.setArmorContents(armor);
        inv.setItemInOffHand(layout[36]);
        inv.setHeldItemSlot(0);
        p.setItemOnCursor(null);
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        for (PotionEffect e : kit.effects) p.addPotionEffect(e);
        resetVitals(p);
        // Mace cooldown kits (e.g. Custom SMP): the mace starts locked and re-locks after every landed hit.
        if (kit.rules.maceCooldownTicks() > 0 && kit.hasMaterial(Material.MACE)) p.setCooldown(Material.MACE, kit.rules.maceCooldownTicks());
        if (p.getGameMode() != GameMode.SURVIVAL) p.setGameMode(GameMode.SURVIVAL);
    }

    public static void resetVitals(Player p) {
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(max == null ? 20.0 : max.getValue());
        p.setAbsorptionAmount(0);
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setExhaustion(0f);
        p.setFireTicks(0);
        p.setFreezeTicks(0);
        p.setFallDistance(0f);
        p.setArrowsInBody(0);
        p.setLevel(0);
        p.setExp(0f);
        p.setNoDamageTicks(0);
        p.clearActiveItem();
        for (org.bukkit.Material m : COOLDOWN_ITEMS) p.setCooldown(m, 0);
    }

    private static final org.bukkit.Material[] COOLDOWN_ITEMS = {org.bukkit.Material.ENDER_PEARL, org.bukkit.Material.CHORUS_FRUIT,
        org.bukkit.Material.SHIELD, org.bukkit.Material.WIND_CHARGE, org.bukkit.Material.MACE, org.bukkit.Material.GOAT_HORN,
        org.bukkit.Material.TRIDENT, org.bukkit.Material.ENCHANTED_GOLDEN_APPLE, org.bukkit.Material.GOLDEN_APPLE, org.bukkit.Material.TOTEM_OF_UNDYING};
}
