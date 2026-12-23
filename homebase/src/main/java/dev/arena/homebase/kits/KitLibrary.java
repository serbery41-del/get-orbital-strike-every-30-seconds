package dev.arena.homebase.kits;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.arena.homebase.HomebasePlugin;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * Every kit Homebase knows: the 623 bundled kits imported from KIts.zip (resources/kits, VexBot's slot layout:
 * 0-8 hotbar, 9-35 inventory, 36 boots, 37 leggings, 38 chestplate, 39 helmet, 40 offhand, optional "ender"),
 * plus kits admins save in game (data.yml "kits.<name>"). Saved kits with the same name win over bundled ones.
 * Kit items are data only: nothing inside a kit (books, block data, custom data) is ever run as a command.
 */
public final class KitLibrary {
    public record Kit(String name, String source, String group, ItemStack[] inv, ItemStack[] ender, int failed) {
        public int items() { int n = 0; for (ItemStack i : inv) if (i != null && !i.getType().isAir()) n++; for (ItemStack i : ender) if (i != null && !i.getType().isAir()) n++; return n; }
        public ItemStack firstPicture() {
            for (int slot : new int[]{38, 0, 39, 1, 40}) if (inv[slot] != null && !inv[slot].getType().isAir()) return inv[slot];
            for (ItemStack i : inv) if (i != null && !i.getType().isAir()) return i;
            return new ItemStack(Material.BUNDLE);
        }
    }
    private record Meta(String id, int items, String group) {}

    private final HomebasePlugin hb;
    private final Map<String, Meta> bundled = new LinkedHashMap<>();
    private final Map<String, Kit> cache = new HashMap<>();

    public KitLibrary(HomebasePlugin hb) {
        this.hb = hb;
        try (InputStream in = KitLibrary.class.getResourceAsStream("/kits/index.json")) {
            if (in != null) {
                JsonObject idx = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                for (JsonElement e : idx.getAsJsonArray("kits")) {
                    JsonObject k = e.getAsJsonObject();
                    String id = k.get("id").getAsString();
                    bundled.put(id, new Meta(id, k.get("items").getAsInt(), k.has("group") && !k.get("group").isJsonNull() ? k.get("group").getAsString() : "other"));
                }
            }
        } catch (Exception e) { hb.getLogger().warning("Could not read bundled kits: " + e); }
    }

    public static String clean(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT).trim().replace(' ', '_');
        if (!n.matches("[a-z0-9_\\-]{1,32}")) throw new IllegalArgumentException("Kit names: letters, numbers, - and _ (max 32)");
        return n;
    }

    public int bundledCount() { return bundled.size(); }
    public Set<String> custom() { return new TreeSet<>(hb.store.keys("kits")); }
    public boolean bundledOn() { return hb.getConfig().getBoolean("features.kits.bundled", true); }
    /** Custom kits first (alphabetical), then bundled kits in archive order. */
    public List<String> names() {
        LinkedHashSet<String> all = new LinkedHashSet<>(custom());
        if (bundledOn()) all.addAll(bundled.keySet());
        return new ArrayList<>(all);
    }
    public int count() { return names().size(); }
    public boolean exists(String name) { return custom().contains(name) || (bundledOn() && bundled.containsKey(name)); }
    public boolean isCustom(String name) { return custom().contains(name); }
    public String group(String name) { if (isCustom(name)) return "saved"; Meta m = bundled.get(name); return m == null ? "?" : m.group; }
    public List<String> groups() {
        LinkedHashSet<String> g = new LinkedHashSet<>();
        if (!custom().isEmpty()) g.add("saved");
        for (String n : names()) g.add(group(n));
        return new ArrayList<>(g);
    }
    public List<String> inGroup(String group) { return names().stream().filter(n -> group == null || group.equals(group(n))).toList(); }
    public String summary(String name) {
        if (isCustom(name)) { Kit k = load(name); return "saved in game · " + (k == null ? 0 : k.items()) + " items"; }
        Meta m = bundled.get(name);
        return m == null ? "missing" : m.group + " · " + m.items + " items · KIts.zip";
    }
    public List<String> search(String q) {
        String n = q.toLowerCase(Locale.ROOT).trim();
        if (n.isEmpty()) return List.of();
        return names().stream().filter(k -> k.contains(n)).limit(12).toList();
    }

    /** Loads (and caches) a kit; null when it doesn't exist. */
    public Kit load(String name) {
        if (isCustom(name)) return fromStore(name);
        if (!bundledOn() || !bundled.containsKey(name)) return null;
        return cache.computeIfAbsent(name, this::fromResource);
    }

    private Kit fromStore(String name) {
        ItemStack[] inv = new ItemStack[41], ender = new ItemStack[27];
        Object raw = hb.store.get("kits." + name);
        if (raw instanceof List<?> l) for (int n = 0; n < Math.min(41, l.size()); n++) if (l.get(n) instanceof ItemStack i) inv[n] = i;
        Object e = hb.store.get("kit_ender." + name);
        if (e instanceof List<?> l) for (int n = 0; n < Math.min(27, l.size()); n++) if (l.get(n) instanceof ItemStack i) ender[n] = i;
        return new Kit(name, "saved", "saved", inv, ender, 0);
    }

    private Kit fromResource(String name) {
        ItemStack[] inv = new ItemStack[41], ender = new ItemStack[27];
        int failed = 0;
        try (InputStream in = KitLibrary.class.getResourceAsStream("/kits/" + name + ".json")) {
            if (in == null) return null;
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : root.entrySet()) {
                if (e.getKey().equals("ender") && e.getValue().isJsonObject()) {
                    for (Map.Entry<String, JsonElement> s : e.getValue().getAsJsonObject().entrySet()) {
                        int slot = slot(s.getKey(), 27);
                        if (slot < 0) continue;
                        ItemStack it = item(s.getValue());
                        if (it == null) failed++; else ender[slot] = it;
                    }
                    continue;
                }
                int slot = slot(e.getKey(), 41);
                if (slot < 0) continue;
                ItemStack it = item(e.getValue());
                if (it == null) failed++; else inv[slot] = it;
            }
        } catch (Exception ex) { hb.getLogger().warning("Kit " + name + " could not be read: " + ex); return null; }
        Meta m = bundled.get(name);
        return new Kit(name, "KIts.zip", m == null ? "other" : m.group, inv, ender, failed);
    }

    private static int slot(String key, int size) {
        try { int s = Integer.parseInt(key); return s >= 0 && s < size ? s : -1; } catch (NumberFormatException e) { return -1; }
    }

    /** Some kit files write true as 1 (also inside shulker boxes and bundles), which the JSON codec rejects. */
    private static void booleans(JsonElement el) {
        if (el.isJsonArray()) el.getAsJsonArray().forEach(KitLibrary::booleans);
        if (!el.isJsonObject()) return;
        JsonObject o = el.getAsJsonObject();
        JsonElement glint = o.get("minecraft:enchantment_glint_override");
        if (glint != null && glint.isJsonPrimitive() && glint.getAsJsonPrimitive().isNumber()) o.addProperty("minecraft:enchantment_glint_override", glint.getAsInt() != 0);
        o.entrySet().forEach(e -> booleans(e.getValue()));
    }

    /** One kit item, through Paper's JSON item codec (the same component format as /give). */
    public static ItemStack item(JsonElement el) {
        if (el == null || !el.isJsonObject()) return null;
        try {
            JsonObject o = el.getAsJsonObject().deepCopy();
            o.remove("vexbot:nbt");
            booleans(o);
            if (!o.has("count")) o.addProperty("count", 1);
            o.addProperty("DataVersion", Bukkit.getUnsafe().getDataVersion());
            return Bukkit.getUnsafe().deserializeItemFromJson(o);
        } catch (Exception e) { return null; }
    }

    // ---------- saving ----------
    public void save(String name, Player p) {
        hb.store.set("kits." + name, Arrays.asList(p.getInventory().getContents()));
        hb.store.set("kit_ender." + name, Arrays.asList(p.getEnderChest().getContents()));
    }
    public void delete(String name) { hb.store.set("kits." + name, null); hb.store.set("kit_ender." + name, null); }

    // ---------- giving ----------
    /**
     * Puts a kit on a player. replace=true clears the inventory first and places every item in its own slot
     * (armour on, offhand filled); replace=false adds the items and drops what doesn't fit. Banned items are skipped.
     * Returns {given, skippedBanned}.
     */
    public int[] apply(Player p, Kit k, boolean replace, boolean ender) {
        int given = 0, banned = 0;
        PlayerInventory inv = p.getInventory();
        if (replace) inv.clear();
        for (int slot = 0; slot < 41; slot++) {
            ItemStack i = k.inv()[slot];
            if (i == null || i.getType().isAir()) continue;
            if (hb.bans.banned(i.getType())) { banned++; continue; }
            if (replace) inv.setItem(slot, i.clone());
            else inv.addItem(i.clone()).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
            given++;
        }
        if (ender) {
            if (replace) p.getEnderChest().clear();
            for (int slot = 0; slot < 27; slot++) {
                ItemStack i = k.ender()[slot];
                if (i == null || i.getType().isAir()) continue;
                if (hb.bans.banned(i.getType())) { banned++; continue; }
                if (replace) p.getEnderChest().setItem(slot, i.clone()); else p.getEnderChest().addItem(i.clone());
                given++;
            }
        }
        p.updateInventory();
        return new int[]{given, banned};
    }

    /** The bundled Null kit for a given Null rank (saved kits with the same name win). */
    public Kit nullKit() {
        return nullKit(dev.arena.homebase.bots.Names.NullRank.SOLDIER);
    }

    public Kit nullKit(dev.arena.homebase.bots.Names.NullRank rank) {
        String[] order = switch (rank) {
            case COMMANDER -> new String[]{"nullcommander", "null_________", "null____y____", "nullsolider"};
            case GENERAL -> new String[]{"null_lead", "null_chungie", "null_sup", "nullsolider"};
            case SOLDIER -> new String[]{"nullsolider"};
        };
        for (String id : order) {
            Kit k = bundled(id);
            if (k != null) return k;
        }
        return bundled("nullsolider");
    }

    /** A kit that ships with the plugin (or the saved kit replacing it), even if bundled kits are switched off. */
    public Kit bundled(String name) {
        return isCustom(name) ? fromStore(name) : cache.computeIfAbsent(name, this::fromResource);
    }

    /** Armour, main hand (slot 0) and offhand of a kit onto any living thing (bots, mannequins). */
    public void wear(EntityEquipment eq, Kit k) {
        if (k.inv()[39] != null) eq.setHelmet(k.inv()[39].clone());
        if (k.inv()[38] != null) eq.setChestplate(k.inv()[38].clone());
        if (k.inv()[37] != null) eq.setLeggings(k.inv()[37].clone());
        if (k.inv()[36] != null) eq.setBoots(k.inv()[36].clone());
        ItemStack hand = k.inv()[0];
        // Kits with an empty first slot: take the first weapon on the hotbar.
        for (int slot = 1; hand == null && slot < 9; slot++)
            if (k.inv()[slot] != null && (k.inv()[slot].getType().name().endsWith("_SWORD") || k.inv()[slot].getType().name().endsWith("_AXE") || k.inv()[slot].getType() == Material.MACE)) hand = k.inv()[slot];
        if (hand != null) eq.setItemInMainHand(hand.clone());
        if (k.inv()[40] != null) eq.setItemInOffHand(k.inv()[40].clone());
    }

    /** Parses every bundled kit; used by the self-test. Returns {kits, items, failedItems, missingKits}. */
    public int[] verifyAll() {
        int kits = 0, items = 0, failed = 0, missing = 0;
        for (String n : bundled.keySet()) {
            Kit k = cache.computeIfAbsent(n, this::fromResource);
            if (k == null) { missing++; continue; }
            kits++; items += k.items(); failed += k.failed();
        }
        return new int[]{kits, items, failed, missing};
    }
}
