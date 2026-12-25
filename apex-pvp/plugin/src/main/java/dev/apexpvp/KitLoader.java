package dev.apexpvp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.BlockState;
import org.bukkit.block.ShulkerBox;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Logger;

/**
 * Reads/writes ApexPvP kit JSON in the slot format used by KIts.zip and the
 * v2 generated kits: {"0": {"id": "minecraft:bow", "count": 1,
 * "components": {"minecraft:enchantments": {"minecraft:power": 5}, ...}}, ...}
 * Slots 0-35 inventory, 36 boots, 37 leggings, 38 chestplate, 39 helmet,
 * 40 offhand.
 */
public final class KitLoader {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Logger LOG = Bukkit.getLogger();
    private static final Set<String> WARNED = new HashSet<>();

    private KitLoader() {
    }

    public static void init(Logger logger) {
        LOG = logger;
    }

    // ------------------------------------------------------------------ read

    public static Map<Integer, ItemStack> readKit(File file) throws IOException {
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            return parseKit(reader);
        }
    }

    public static Map<Integer, ItemStack> parseKit(InputStream in) throws IOException {
        try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return parseKit(reader);
        }
    }

    public static Map<Integer, ItemStack> parseKit(Reader reader) {
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        return parseKit(root);
    }

    public static Map<Integer, ItemStack> parseKit(JsonObject root) {
        Map<Integer, ItemStack> kit = new TreeMap<>();
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            final int slot;
            try {
                slot = Integer.parseInt(e.getKey());
            } catch (NumberFormatException ex) {
                continue;
            }
            if (!e.getValue().isJsonObject()) {
                continue;
            }
            ItemStack stack = parseItem(e.getValue().getAsJsonObject());
            if (stack != null) {
                kit.put(slot, stack);
            }
        }
        return kit;
    }

    public static ItemStack parseItem(JsonObject obj) {
        if (obj == null || !obj.has("id")) {
            return null;
        }
        String rawId = obj.get("id").getAsString();
        String name = rawId.contains(":") ? rawId.substring(rawId.indexOf(':') + 1) : rawId;
        final Material type;
        try {
            type = Material.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            warnOnce("unknown material " + rawId + " - item skipped");
            return null;
        }
        int count = obj.has("count") ? Math.max(1, obj.get("count").getAsInt()) : 1;
        ItemStack stack = new ItemStack(type, count);
        if (!obj.has("components") || !obj.get("components").isJsonObject()) {
            return stack;
        }
        JsonObject comps = obj.getAsJsonObject("components");
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }

        // container contents (shulker boxes): [{"slot":0,"item":{...}}, ...]
        if (comps.has("minecraft:container") && meta instanceof BlockStateMeta bsm) {
            BlockState state = bsm.getBlockState();
            if (state instanceof ShulkerBox box) {
                Inventory inv = box.getInventory();
                for (JsonElement el : comps.getAsJsonArray("minecraft:container")) {
                    JsonObject entry = el.getAsJsonObject();
                    int s = entry.has("slot") ? entry.get("slot").getAsInt() : -1;
                    if (s < 0 || s > 26 || !entry.has("item")) {
                        continue;
                    }
                    ItemStack inner = parseItem(entry.getAsJsonObject("item"));
                    if (inner != null) {
                        inv.setItem(s, inner);
                    }
                }
                bsm.setBlockState(box);
            }
        }

        // enchantments: {"minecraft:sharpness":5, ...} (flat map)
        if (comps.has("minecraft:enchantments") && comps.get("minecraft:enchantments").isJsonObject()) {
            JsonObject ench = comps.getAsJsonObject("minecraft:enchantments");
            for (Map.Entry<String, JsonElement> e : ench.entrySet()) {
                NamespacedKey key = NamespacedKey.fromString(e.getKey());
                if (key == null) {
                    continue;
                }
                Enchantment enchantment = Enchantment.getByKey(key);
                if (enchantment == null) {
                    continue;
                }
                int lvl = e.getValue().getAsInt();
                if (meta instanceof EnchantmentStorageMeta stored && type == Material.ENCHANTED_BOOK) {
                    stored.addStoredEnchant(enchantment, lvl, true);
                } else {
                    meta.addEnchant(enchantment, lvl, true);
                }
            }
        }

        // potion contents: {"potion":"minecraft:strong_strength"}
        if (comps.has("minecraft:potion_contents") && meta instanceof PotionMeta potionMeta) {
            JsonObject pc = comps.getAsJsonObject("minecraft:potion_contents");
            if (pc.has("potion")) {
                String suffix = pc.get("potion").getAsString();
                String simple = suffix.contains(":") ? suffix.substring(suffix.indexOf(':') + 1) : suffix;
                try {
                    potionMeta.setBasePotionType(PotionType.valueOf(simple.toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException ex) {
                    warnOnce("unknown potion type " + suffix + " - plain potion used");
                }
            }
        }

        // loaded crossbow: [{"id":"minecraft:arrow",...}]
        if (comps.has("minecraft:charged_projectiles") && meta instanceof CrossbowMeta crossbow) {
            List<ItemStack> charged = new ArrayList<>();
            for (JsonElement el : comps.getAsJsonArray("minecraft:charged_projectiles")) {
                ItemStack projectile = parseItem(el.getAsJsonObject());
                if (projectile != null) {
                    charged.add(projectile);
                }
            }
            crossbow.setChargedProjectiles(charged);
        }

        // display name / lore (plain text extraction)
        if (comps.has("minecraft:custom_name")) {
            String text = componentText(comps.get("minecraft:custom_name"));
            if (!text.isEmpty()) {
                meta.displayName(Component.text(text));
            }
        }
        if (comps.has("minecraft:lore") && comps.get("minecraft:lore").isJsonArray()) {
            List<Component> lore = new ArrayList<>();
            for (JsonElement el : comps.getAsJsonArray("minecraft:lore")) {
                String text = componentText(el);
                if (!text.isBlank()) {
                    lore.add(Component.text(text));
                }
            }
            if (!lore.isEmpty()) {
                meta.lore(lore);
            }
        }

        // Everything else (trim, fireworks, banner patterns, damage_resistant,
        // consumable, intangible_projectile, ...) is cosmetic/metadata and is
        // intentionally dropped: the v2 kits play identically without it.
        stack.setItemMeta(meta);
        return stack;
    }

    /** Best-effort plain text from a JSON text component ({"text":..,"extra":[..]} or a string). */
    static String componentText(JsonElement el) {
        if (el == null) {
            return "";
        }
        if (el.isJsonPrimitive()) {
            return el.getAsString();
        }
        if (!el.isJsonObject()) {
            return "";
        }
        JsonObject obj = el.getAsJsonObject();
        StringBuilder sb = new StringBuilder();
        if (obj.has("text")) {
            sb.append(obj.get("text").getAsString());
        }
        if (obj.has("extra") && obj.get("extra").isJsonArray()) {
            for (JsonElement extra : obj.getAsJsonArray("extra")) {
                sb.append(componentText(extra));
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ write

    public static void writeKit(File file, Map<Integer, ItemStack> kit) throws IOException {
        if (file.getParentFile() != null) {
            Files.createDirectories(file.getParentFile().toPath());
        }
        Files.writeString(file.toPath(), GSON.toJson(serializeKit(kit)), StandardCharsets.UTF_8);
    }

    public static JsonObject serializeKit(Map<Integer, ItemStack> kit) {
        JsonObject root = new JsonObject();
        for (Map.Entry<Integer, ItemStack> e : new TreeMap<>(kit).entrySet()) {
            if (e.getValue() != null && e.getValue().getType() != Material.AIR) {
                root.add(String.valueOf(e.getKey()), serializeItem(e.getValue()));
            }
        }
        return root;
    }

    public static JsonObject serializeItem(ItemStack stack) {
        JsonObject obj = new JsonObject();
        obj.addProperty("id", "minecraft:" + stack.getType().name().toLowerCase(Locale.ROOT));
        obj.addProperty("count", stack.getAmount());
        JsonObject comps = new JsonObject();
        ItemMeta meta = stack.getItemMeta();

        if (meta != null) {
            Map<Enchantment, Integer> enchants = meta instanceof EnchantmentStorageMeta stored
                    ? stored.getStoredEnchants() : meta.getEnchants();
            if (!enchants.isEmpty()) {
                JsonObject ench = new JsonObject();
                for (Map.Entry<Enchantment, Integer> e : enchants.entrySet()) {
                    ench.addProperty(e.getKey().getKey().toString(), e.getValue());
                }
                comps.add("minecraft:enchantments", ench);
            }
            if (meta instanceof PotionMeta potionMeta && potionMeta.getBasePotionType() != null) {
                JsonObject pc = new JsonObject();
                pc.addProperty("potion",
                        "minecraft:" + potionMeta.getBasePotionType().name().toLowerCase(Locale.ROOT));
                comps.add("minecraft:potion_contents", pc);
            }
            if (meta instanceof CrossbowMeta crossbow && !crossbow.getChargedProjectiles().isEmpty()) {
                JsonArray arr = new JsonArray();
                for (ItemStack projectile : crossbow.getChargedProjectiles()) {
                    arr.add(serializeItem(projectile));
                }
                comps.add("minecraft:charged_projectiles", arr);
            }
            if (meta instanceof BlockStateMeta bsm && bsm.getBlockState() instanceof ShulkerBox box) {
                JsonArray arr = new JsonArray();
                ItemStack[] contents = box.getInventory().getContents();
                for (int i = 0; i < contents.length; i++) {
                    if (contents[i] != null && contents[i].getType() != Material.AIR) {
                        JsonObject entry = new JsonObject();
                        entry.addProperty("slot", i);
                        entry.add("item", serializeItem(contents[i]));
                        arr.add(entry);
                    }
                }
                if (arr.size() > 0) {
                    comps.add("minecraft:container", arr);
                }
            }
            Component displayName = meta.displayName();
            if (displayName != null) {
                String text = PlainTextComponentSerializer.plainText().serialize(displayName);
                if (!text.isEmpty()) {
                    JsonObject name = new JsonObject();
                    name.addProperty("text", text);
                    comps.add("minecraft:custom_name", name);
                }
            }
            List<Component> lore = meta.lore();
            if (lore != null && !lore.isEmpty()) {
                JsonArray arr = new JsonArray();
                for (Component line : lore) {
                    JsonObject o = new JsonObject();
                    o.addProperty("text", PlainTextComponentSerializer.plainText().serialize(line));
                    arr.add(o);
                }
                comps.add("minecraft:lore", arr);
            }
        }

        if (comps.size() > 0) {
            obj.add("components", comps);
        }
        return obj;
    }

    // ------------------------------------------------------------- inventory

    /** Snapshot a player's full kit (slots 0-40) as a clone map. */
    public static Map<Integer, ItemStack> snapshot(Player player) {
        Map<Integer, ItemStack> kit = new TreeMap<>();
        PlayerInventory inv = player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s != null && s.getType() != Material.AIR) {
                kit.put(i, s.clone());
            }
        }
        if (inv.getBoots() != null) kit.put(36, inv.getBoots().clone());
        if (inv.getLeggings() != null) kit.put(37, inv.getLeggings().clone());
        if (inv.getChestplate() != null) kit.put(38, inv.getChestplate().clone());
        if (inv.getHelmet() != null) kit.put(39, inv.getHelmet().clone());
        ItemStack off = inv.getItemInOffHand();
        if (off != null && off.getType() != Material.AIR) {
            kit.put(40, off.clone());
        }
        return kit;
    }

    /** Replace a player's whole inventory/armor/offhand with the kit (null = empty). */
    public static void apply(Player player, Map<Integer, ItemStack> kit) {
        PlayerInventory inv = player.getInventory();
        inv.clear();
        for (int i = 0; i < 36; i++) {
            inv.setItem(i, clone(kit.get(i)));
        }
        inv.setBoots(clone(kit.get(36)));
        inv.setLeggings(clone(kit.get(37)));
        inv.setChestplate(clone(kit.get(38)));
        inv.setHelmet(clone(kit.get(39)));
        inv.setItemInOffHand(clone(kit.get(40)));
    }

    private static ItemStack clone(ItemStack s) {
        return s == null ? null : s.clone();
    }

    /** Repack inventory slots 0-35 with no interior holes (order preserved). */
    public static void compact(Map<Integer, ItemStack> kit) {
        List<ItemStack> inv = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack s = kit.remove(i);
            if (s != null && s.getType() != Material.AIR && s.getAmount() > 0) {
                inv.add(s);
            }
        }
        for (int i = 0; i < inv.size(); i++) {
            kit.put(i, inv.get(i));
        }
    }

    static Map<String, String> readStringMap(File file) {
        if (!file.exists()) {
            return new LinkedHashMap<>();
        }
        try (Reader r = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            Map<String, String> map = GSON.fromJson(r, new TypeToken<Map<String, String>>() {}.getType());
            return map == null ? new LinkedHashMap<>() : map;
        } catch (Exception ex) {
            return new LinkedHashMap<>();
        }
    }

    static void writeStringMap(File file, Map<String, String> map) throws IOException {
        if (file.getParentFile() != null) {
            Files.createDirectories(file.getParentFile().toPath());
        }
        Files.writeString(file.toPath(), GSON.toJson(map), StandardCharsets.UTF_8);
    }

    private static void warnOnce(String msg) {
        if (WARNED.add(msg)) {
            LOG.warning("[ApexPvP] " + msg);
        }
    }
}
