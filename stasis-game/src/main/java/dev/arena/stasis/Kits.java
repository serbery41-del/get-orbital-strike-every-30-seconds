package dev.arena.stasis;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.logging.Logger;

/** Builds the starting kit every player gets. */
public final class Kits {
    private final List<ItemSpec> alwaysExtras;
    private final List<ItemSpec> randomPool;
    private final int randomCount;

    public Kits(List<ItemSpec> alwaysExtras, List<ItemSpec> randomPool, int randomCount) {
        this.alwaysExtras = List.copyOf(alwaysExtras);
        this.randomPool = List.copyOf(randomPool);
        this.randomCount = Math.max(0, randomCount);
    }

    /** Parses the config pool, dropping (and logging) entries that do not name a real item. */
    public static List<ItemSpec> parsePool(String section, List<String> lines, Logger log) {
        List<ItemSpec> out = new ArrayList<>();
        for (String line : lines) {
            try {
                ItemSpec spec = ItemSpec.parse(line);
                Material m = Material.matchMaterial(spec.material());
                if (m == null || !m.isItem() || m.isAir()) {
                    log.warning(section + ": unknown item '" + spec.material() + "' in \"" + line + "\" (skipped)");
                    continue;
                }
                if (toItem(spec, log) == null) continue;
                out.add(spec);
            } catch (IllegalArgumentException ex) {
                log.warning(section + ": could not read \"" + line + "\": " + ex.getMessage() + " (skipped)");
            }
        }
        return out;
    }

    /** Clears the player's inventory and gives the full game kit. Returns the names of the random extras. */
    public List<String> give(Player player, Random random, Logger log) {
        PlayerInventory inv = player.getInventory();
        inv.clear();

        inv.setHelmet(armor(Material.DIAMOND_HELMET, false));
        inv.setChestplate(armor(Material.DIAMOND_CHESTPLATE, false));
        inv.setLeggings(armor(Material.DIAMOND_LEGGINGS, false));
        inv.setBoots(armor(Material.DIAMOND_BOOTS, true));
        inv.setItemInOffHand(new ItemStack(Material.TOTEM_OF_UNDYING));

        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        sword.addEnchantment(Enchantment.SHARPNESS, 4);
        ItemStack axe = new ItemStack(Material.DIAMOND_AXE);
        axe.addEnchantment(Enchantment.SHARPNESS, 3);
        ItemStack shield = new ItemStack(Material.SHIELD);
        shield.addEnchantment(Enchantment.MENDING, 1);
        shield.addEnchantment(Enchantment.UNBREAKING, 3);

        inv.setItem(0, sword);
        inv.setItem(1, axe);
        inv.setItem(2, new ItemStack(Material.GOLDEN_APPLE, 16));
        inv.setItem(3, new ItemStack(Material.WATER_BUCKET));
        inv.setItem(4, new ItemStack(Material.COBWEB, 32));
        inv.setItem(5, new ItemStack(Material.TNT, 4));
        inv.setItem(6, new ItemStack(Material.FLINT_AND_STEEL));
        inv.setItem(7, potion(PotionType.LONG_STRENGTH));
        inv.setItem(8, shield);

        inv.setItem(9, potion(PotionType.LONG_STRENGTH));
        inv.setItem(10, potion(PotionType.LONG_STRENGTH));
        inv.setItem(11, potion(PotionType.LONG_SWIFTNESS));
        inv.setItem(12, potion(PotionType.LONG_SWIFTNESS));
        inv.setItem(13, new ItemStack(Material.WATER_BUCKET));
        inv.setItem(14, new ItemStack(Material.WATER_BUCKET));
        inv.setItem(15, new ItemStack(Material.TOTEM_OF_UNDYING));

        for (ItemSpec spec : alwaysExtras) {
            ItemStack item = toItem(spec, log);
            if (item != null) inv.addItem(item);
        }
        List<String> extras = new ArrayList<>();
        if (!randomPool.isEmpty() && randomCount > 0) {
            List<ItemSpec> shuffled = new ArrayList<>(randomPool);
            Collections.shuffle(shuffled, random);
            for (int i = 0; i < Math.min(randomCount, shuffled.size()); i++) {
                ItemStack item = toItem(shuffled.get(i), log);
                if (item == null) continue;
                inv.addItem(item);
                extras.add(shuffled.get(i).amount() + "x " + shuffled.get(i).material().toLowerCase(Locale.ROOT));
            }
        }
        player.updateInventory();
        return extras;
    }

    private static ItemStack armor(Material type, boolean boots) {
        ItemStack item = new ItemStack(type);
        item.addEnchantment(Enchantment.PROTECTION, 4);
        item.addEnchantment(Enchantment.UNBREAKING, 3);
        item.addEnchantment(Enchantment.MENDING, 1);
        if (boots) item.addEnchantment(Enchantment.FEATHER_FALLING, 4);
        return item;
    }

    private static ItemStack potion(PotionType type) {
        return potion(Material.POTION, type);
    }

    private static ItemStack potion(Material material, PotionType type) {
        ItemStack item = new ItemStack(material);
        item.editMeta(PotionMeta.class, meta -> meta.setBasePotionType(type));
        return item;
    }

    static ItemStack toItem(ItemSpec spec, Logger log) {
        Material m = Material.matchMaterial(spec.material());
        if (m == null || !m.isItem() || m.isAir()) return null;
        ItemStack item;
        if (spec.potion() != null) {
            if (m != Material.POTION && m != Material.SPLASH_POTION && m != Material.LINGERING_POTION && m != Material.TIPPED_ARROW) {
                log.warning("kit item: potion: only works on potions/tipped arrows (" + spec.material() + ")");
                return null;
            }
            PotionType type;
            try {
                type = PotionType.valueOf(spec.potion().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                log.warning("kit item: unknown potion '" + spec.potion() + "'");
                return null;
            }
            item = potion(m, type);
        } else {
            item = new ItemStack(m);
        }
        item.setAmount(Math.min(spec.amount(), item.getMaxStackSize()));
        for (var e : spec.enchantments().entrySet()) {
            Enchantment enchant = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(NamespacedKey.minecraft(e.getKey()));
            if (enchant == null) {
                log.warning("kit item: unknown enchantment '" + e.getKey() + "'");
                return null;
            }
            item.addUnsafeEnchantment(enchant, e.getValue());
        }
        return item;
    }
}
