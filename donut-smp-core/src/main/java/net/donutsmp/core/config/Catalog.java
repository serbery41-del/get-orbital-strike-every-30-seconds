package net.donutsmp.core.config;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.donutsmp.core.DonutSMPCore;
import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;

/** Server Shop and Shard Shop catalogs parsed from shop.yml / shard-shop.yml (prices converted to exact cents). */
public final class Catalog {
    public record ShopItem(Material material, String category, long buyCents, long sellCents, EntityType spawnerType) {}
    public record ShardItem(Material material, String displayName, long shards, int amount, EntityType spawnerType) {}

    /** Builds an item stack, stamping mob-spawner entity data when {@code spawnerType} is set. */
    public static ItemStack buildStack(Material material, EntityType spawnerType, int amount) {
        ItemStack stack = new ItemStack(material, amount);
        if (spawnerType != null && material == Material.SPAWNER) {
            ItemMeta meta = stack.getItemMeta();
            if (meta instanceof BlockStateMeta bsm) {
                BlockState state = bsm.getBlockState();
                if (state instanceof CreatureSpawner cs) {
                    cs.setSpawnedType(spawnerType);
                    bsm.setBlockState(cs);
                    stack.setItemMeta(bsm);
                }
            }
        }
        return stack;
    }

    private final List<ShopItem> shopItems;
    private final Map<String, List<ShopItem>> byCategory;
    private final Map<Material, ShopItem> byMaterial;
    private final List<ShardItem> shardItems;

    public Catalog(DonutSMPCore plugin) {
        plugin.saveResourceIfMissing("shop.yml");
        plugin.saveResourceIfMissing("shard-shop.yml");

        List<ShopItem> shop = new ArrayList<>();
        Map<String, List<ShopItem>> cats = new LinkedHashMap<>();
        Map<Material, ShopItem> byMat = new LinkedHashMap<>();
        YamlConfiguration shopYml = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "shop.yml"));
        for (Object entry : shopYml.getMapList("items")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = (Map<String, Object>) entry;
            String matName = String.valueOf(raw.getOrDefault("material", "")).toUpperCase();
            Material m = Material.matchMaterial(matName);
            EntityType spawnerType = null;
            if (m == null && matName.endsWith("_SPAWNER")) {
                // Vanilla has no per-mob spawner items: PIG_SPAWNER -> SPAWNER block + entity meta.
                try {
                    spawnerType = EntityType.valueOf(matName.substring(0, matName.length() - "_SPAWNER".length()));
                    m = Material.SPAWNER;
                } catch (IllegalArgumentException ignored) {}
            }
            if (m == null || !m.isItem()) {
                plugin.getLogger().warning("shop.yml: unknown material '" + matName + "', skipped");
                continue;
            }
            long buy = Messages.dollarsToCents(asDouble(raw.get("buy")));
            long sell = Messages.dollarsToCents(asDouble(raw.get("sell")));
            String cat = String.valueOf(raw.getOrDefault("category", "misc")).toLowerCase();
            ShopItem item = new ShopItem(m, cat, buy, sell, spawnerType);
            shop.add(item);
            cats.computeIfAbsent(cat, k -> new ArrayList<>()).add(item);
            byMat.putIfAbsent(m, item);
        }
        this.shopItems = List.copyOf(shop);
        this.byCategory = cats;
        this.byMaterial = byMat;

        List<ShardItem> shards = new ArrayList<>();
        YamlConfiguration shardYml = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "shard-shop.yml"));
        for (Object entry : shardYml.getMapList("items")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = (Map<String, Object>) entry;
            String matName = String.valueOf(raw.getOrDefault("material", "")).toUpperCase();
            Material m = Material.matchMaterial(matName);
            EntityType spawnerType = null;
            if (m == null && matName.endsWith("_SPAWNER")) {
                try {
                    spawnerType = EntityType.valueOf(matName.substring(0, matName.length() - "_SPAWNER".length()));
                    m = Material.SPAWNER;
                } catch (IllegalArgumentException ignored) {}
            }
            if (m == null || !m.isItem()) {
                plugin.getLogger().warning("shard-shop.yml: unknown material '" + matName + "', skipped");
                continue;
            }
            long price = Math.max(0, asLong(raw.get("shards")));
            String name = String.valueOf(raw.getOrDefault("name", m.name()));
            int amount = (int) Math.max(1, Math.min(64, asLong(raw.getOrDefault("amount", 1))));
            shards.add(new ShardItem(m, name, price, amount, spawnerType));
        }
        this.shardItems = List.copyOf(shards);
        plugin.getLogger().info("Catalog loaded: " + shop.size() + " shop items, " + shards.size() + " shard items");
    }

    private static double asDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o == null) return 0;
        try { return Double.parseDouble(String.valueOf(o)); } catch (NumberFormatException e) { return 0; }
    }

    private static long asLong(Object o) {
        if (o instanceof Number n) return n.longValue();
        if (o == null) return 0;
        try { return Long.parseLong(String.valueOf(o)); } catch (NumberFormatException e) { return 0; }
    }

    public List<ShopItem> shopItems() { return shopItems; }
    public List<ShardItem> shardItems() { return shardItems; }
    public Map<String, List<ShopItem>> categories() { return byCategory; }
    public List<ShopItem> inCategory(String category) { return byCategory.getOrDefault(category, List.of()); }

    /** Sell price in cents (0 = not sellable / not stocked). */
    public long sellPrice(Material m) {
        ShopItem item = byMaterial.get(m);
        return item == null ? 0 : item.sellCents();
    }

    public ShopItem shopItem(Material m) { return byMaterial.get(m); }

    /** Human-readable category names for dialogues. */
    public static String categoryName(String category) {
        return switch (category.toLowerCase()) {
            case "blocks" -> "Blocks";
            case "farming" -> "Farming";
            case "spawners" -> "Spawners";
            case "redstone" -> "Redstone";
            case "ores" -> "Ores & Ingots";
            case "gear" -> "Gear & PvP";
            case "potions" -> "Potions";
            case "food" -> "Food";
            case "misc" -> "Miscellaneous";
            default -> category;
        };
    }

    @SuppressWarnings("unused")
    private static ConfigurationSection unused(ConfigurationSection s) { return s; }
}
