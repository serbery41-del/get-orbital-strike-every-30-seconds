package com.apexpvp.kit;

import com.apexpvp.ApexPvP;
import com.apexpvp.arena.ArenaTag;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.logging.Level;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;

/** Loads kits.yml and admin overrides (kit-overrides.yml, written by /apexpvp kit save). */
public final class KitRegistry {
    private final ApexPvP plugin;
    private final Map<String, Kit> kits = new LinkedHashMap<>();
    private final File overridesFile;
    private YamlConfiguration overrides;

    public KitRegistry(ApexPvP plugin) {
        this.plugin = plugin;
        this.overridesFile = new File(plugin.getDataFolder(), "kit-overrides.yml");
    }

    public void load() {
        kits.clear();
        File file = new File(plugin.getDataFolder(), "kits.yml");
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        overrides = YamlConfiguration.loadConfiguration(overridesFile);
        ConfigurationSection root = yml.getConfigurationSection("kits");
        if (root == null) {
            plugin.getLogger().severe("kits.yml has no 'kits:' section; no kits loaded");
            return;
        }
        for (String id : root.getKeys(false)) {
            try {
                Kit k = parse(id.toLowerCase(Locale.ROOT), root.getConfigurationSection(id));
                kits.put(k.id, k);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Kit '" + id + "' could not be loaded: " + e.getMessage());
            }
        }
        plugin.getLogger().info("Loaded " + kits.size() + " kits");
    }

    private Kit parse(String id, ConfigurationSection s) {
        String name = s.getString("name", id);
        KitCategory cat = KitCategory.parse(s.getString("category"));
        if (cat == null) throw new IllegalArgumentException("unknown category " + s.getString("category"));
        Material icon = Material.matchMaterial(s.getString("icon", "IRON_SWORD"));
        if (icon == null || !icon.isItem()) icon = KitItemParser.material(s.getString("icon-fallback", "iron_sword"));
        List<ArenaTag> tags = new ArrayList<>();
        for (String t : s.getStringList("arena-tags")) {
            ArenaTag tag = ArenaTag.parse(t);
            if (tag == null) throw new IllegalArgumentException("unknown arena tag " + t);
            tags.add(tag);
        }
        if (tags.isEmpty()) tags.add(ArenaTag.FLAT);
        KitRules rules = KitRules.read(s.getConfigurationSection("rules"));
        ItemStack[] contents = new ItemStack[Kit.SIZE];
        List<String> lines = s.getStringList("items");
        if (s.isString("offhand")) lines = new ArrayList<>(lines);
        List<KitItemParser.Parsed> parsed = new ArrayList<>();
        for (String line : lines) {
            parsed.add(KitItemParser.parse(line, w -> plugin.getLogger().warning("Kit " + id + ": " + w)));
        }
        if (s.isString("offhand")) parsed.add(KitItemParser.parse("offhand " + s.getString("offhand"), w -> plugin.getLogger().warning("Kit " + id + ": " + w)));
        boolean mace = false, crystal = false, cart = false, anchor = false;
        for (KitItemParser.Parsed p : parsed) {
            Material m = p.item().getType();
            mace |= m == Material.MACE;
            crystal |= m == Material.END_CRYSTAL;
            cart |= m == Material.TNT_MINECART;
            anchor |= m == Material.RESPAWN_ANCHOR;
        }
        GearFactory.Gear declared = GearFactory.read(s.getConfigurationSection("gear"));
        GearFactory.Gear gear = GearFactory.enforce(declared, cat, mace, crystal, cart, anchor);
        if (!gear.equals(declared)) plugin.getLogger().info("Kit " + id + ": gear adjusted to the gear rule (spec section 6) (" + gear + ")");
        GearFactory.apply(gear, contents);
        boolean maxed = mace || crystal;
        for (KitItemParser.Parsed p : parsed) {
            // Elytra kits wear the elytra from their chestplate item line instead of the gear chestplate.
            boolean elytraChest = p.slot() == Kit.CHEST && p.item().getType() == Material.ELYTRA;
            if (maxed && p.slot() >= Kit.BOOTS && p.slot() <= Kit.HELMET && !elytraChest) {
                plugin.getLogger().warning("Kit " + id + ": armour slot override ignored (maxed netherite is mandatory for mace/crystal kits)");
                continue;
            }
            if (contents[p.slot()] != null && p.slot() < Kit.BOOTS) plugin.getLogger().warning("Kit " + id + ": slot " + p.slot() + " defined twice; keeping the last");
            contents[p.slot()] = p.item();
        }
        List<PotionEffect> effects = new ArrayList<>();
        for (String e : s.getStringList("effects")) effects.add(KitItemParser.effect(e));
        boolean overridden = false;
        String raw = overrides.getString(id);
        if (raw != null && !raw.isBlank()) {
            try {
                ItemStack[] o = ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(raw));
                if (o.length == Kit.SIZE) { contents = normalise(o); overridden = true; }
                else plugin.getLogger().warning("Kit " + id + ": override has " + o.length + " slots, expected " + Kit.SIZE + "; ignored");
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Kit " + id + ": override could not be read (" + e.getMessage() + "); using kits.yml");
            }
        }
        return new Kit(id, name, s.getString("description", ""), cat, icon, tags, s.getBoolean("ranked", true), rules, effects, contents, overridden);
    }

    private static ItemStack[] normalise(ItemStack[] in) {
        ItemStack[] out = new ItemStack[in.length];
        for (int i = 0; i < in.length; i++) out[i] = in[i] == null || in[i].isEmpty() ? null : in[i];
        return out;
    }

    public static ItemStack[] capture(PlayerInventory inv) {
        ItemStack[] c = new ItemStack[Kit.SIZE];
        ItemStack[] storage = inv.getStorageContents();
        for (int i = 0; i < 36 && i < storage.length; i++) c[i] = storage[i] == null || storage[i].isEmpty() ? null : storage[i].clone();
        ItemStack[] armor = inv.getArmorContents();
        for (int i = 0; i < 4 && i < armor.length; i++) c[Kit.BOOTS + i] = armor[i] == null || armor[i].isEmpty() ? null : armor[i].clone();
        ItemStack off = inv.getItemInOffHand();
        c[Kit.OFFHAND] = off.isEmpty() ? null : off.clone();
        return c;
    }

    public void saveOverride(String id, ItemStack[] contents) throws IOException {
        overrides.set(id, Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(contents)));
        overrides.save(overridesFile);
        load();
    }

    public boolean resetOverride(String id) throws IOException {
        if (!overrides.contains(id)) return false;
        overrides.set(id, null);
        overrides.save(overridesFile);
        load();
        return true;
    }

    public Kit get(String id) { return id == null ? null : kits.get(id.toLowerCase(Locale.ROOT)); }

    public Collection<Kit> all() { return Collections.unmodifiableCollection(kits.values()); }

    public List<Kit> byCategory(KitCategory c) {
        List<Kit> out = new ArrayList<>();
        for (Kit k : kits.values()) if (k.category == c) out.add(k);
        return out;
    }

    public Set<String> ids() { return Collections.unmodifiableSet(kits.keySet()); }

    public Set<ArenaTag> usedTags() {
        EnumSet<ArenaTag> s = EnumSet.noneOf(ArenaTag.class);
        for (Kit k : kits.values()) s.addAll(k.arenaTags);
        return s;
    }
}
