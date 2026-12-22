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
import java.util.stream.Collectors;

/** Builds the starting kit every player gets. */
public final class Kits {
    private final List<ItemSpec> alwaysExtras;
    private final List<ItemSpec> randomPool;
    private final int randomCount;
    private final ArmorRules armorRules;

    /**
     * Random armour: every piece is at least diamond with Protection {@code minProtection}. Each piece gets a random
     * Protection level from min to max, {@code netheritePieces} random pieces are netherite for sure, and every other
     * piece is netherite with {@code netheriteChance}.
     */
    public record ArmorRules(int minProtection, int maxProtection, int netheritePieces, double netheriteChance) {
        public ArmorRules {
            minProtection = Math.max(2, Math.min(4, minProtection)); // floor: diamond Protection II
            maxProtection = Math.max(minProtection, Math.min(4, maxProtection));
            netheritePieces = Math.max(0, Math.min(4, netheritePieces));
            netheriteChance = Math.max(0, Math.min(1, netheriteChance));
        }

        public static final ArmorRules DEFAULT = new ArmorRules(2, 3, 1, 0.2);
    }

    /** One rolled armour piece. slot: 0 helmet, 1 chestplate, 2 leggings, 3 boots. */
    public record ArmorPiece(int slot, boolean netherite, int protection) {
        static final String[] NAMES = {"helmet", "chestplate", "leggings", "boots"};

        public String describe() {
            return (netherite ? "netherite_" : "diamond_") + NAMES[slot] + ":prot" + protection;
        }
    }

    /** Rolls the 4 armour pieces. Pure, unit tested. */
    public static List<ArmorPiece> rollArmor(ArmorRules rules, Random random) {
        List<Integer> sure = new ArrayList<>(List.of(0, 1, 2, 3));
        Collections.shuffle(sure, random);
        sure = sure.subList(0, rules.netheritePieces());
        List<ArmorPiece> out = new ArrayList<>(4);
        for (int slot = 0; slot < 4; slot++) {
            boolean netherite = sure.contains(slot) || random.nextDouble() < rules.netheriteChance();
            int prot = rules.minProtection() + random.nextInt(rules.maxProtection() - rules.minProtection() + 1);
            out.add(new ArmorPiece(slot, netherite, prot));
        }
        return out;
    }

    public Kits(List<ItemSpec> alwaysExtras, List<ItemSpec> randomPool, int randomCount, ArmorRules armorRules) {
        this.alwaysExtras = List.copyOf(alwaysExtras);
        this.randomPool = List.copyOf(randomPool);
        this.randomCount = Math.max(0, randomCount);
        this.armorRules = armorRules;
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

    public static final int XP_BOTTLES = 32;
    public static final int WIND_CHARGES = 16;

    /**
     * Clears the player's inventory and gives the full game kit, plus {@code bonus} (a winner's reward picked for
     * this game, or null). Returns the names of the random extras.
     */
    public List<String> give(Player player, Random random, Logger log, ItemSpec bonus) {
        PlayerInventory inv = player.getInventory();
        inv.clear();

        List<ArmorPiece> armor = rollArmor(armorRules, random);
        ItemStack[] worn = new ItemStack[4];
        for (ArmorPiece piece : armor) worn[piece.slot()] = armor(piece);
        inv.setHelmet(worn[0]);
        inv.setChestplate(worn[1]);
        inv.setLeggings(worn[2]);
        inv.setBoots(worn[3]);
        log.info("STASIS_ARMOR " + player.getName() + " " + armor.stream().map(ArmorPiece::describe).collect(Collectors.joining(" ")));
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
        inv.setItem(16, new ItemStack(Material.EXPERIENCE_BOTTLE, XP_BOTTLES));
        inv.setItem(17, new ItemStack(Material.WIND_CHARGE, WIND_CHARGES));

        for (ItemSpec spec : alwaysExtras) {
            List<ItemStack> stacks = toStacks(spec, log);
            if (stacks.isEmpty()) continue;
            if (!fits(inv, stacks)) log.warning("No room for extra item " + spec.format() + " for " + player.getName());
            else for (ItemStack s : stacks) inv.addItem(s);
        }
        if (bonus != null) { // given before the random extras so it always has room
            List<ItemStack> stacks = toStacks(bonus, log);
            for (ItemStack s : stacks) for (ItemStack rest : inv.addItem(s).values())
                player.getWorld().dropItemNaturally(player.getLocation(), rest);
        }
        List<String> extras = new ArrayList<>();
        if (!randomPool.isEmpty() && randomCount > 0) {
            List<ItemSpec> shuffled = new ArrayList<>(randomPool);
            Collections.shuffle(shuffled, random);
            // walk the shuffled pool until randomCount items were given; items that don't fit any more are skipped
            for (int i = 0; i < shuffled.size() && extras.size() < randomCount; i++) {
                List<ItemStack> stacks = toStacks(shuffled.get(i), log);
                if (stacks.isEmpty() || !fits(inv, stacks)) continue;
                for (ItemStack s : stacks) inv.addItem(s);
                ItemSpec spec = shuffled.get(i);
                extras.add(spec.amount() + "x " + spec.material().toLowerCase(Locale.ROOT) + (spec.potion() == null ? "" : "/" + spec.potion()));
            }
            if (extras.size() < Math.min(randomCount, shuffled.size()))
                log.warning("Inventory full: " + player.getName() + " got " + extras.size() + " of " + randomCount + " random items");
        }
        player.updateInventory();
        return extras;
    }

    /** Conservative room check: every stack needs its own empty storage slot. */
    private static boolean fits(PlayerInventory inv, List<ItemStack> stacks) {
        int empty = 0;
        for (ItemStack s : inv.getStorageContents()) if (s == null || s.getType().isAir()) empty++;
        return empty >= stacks.size();
    }

    /** The item as one or more stacks, so e.g. "SPLASH_POTION 3" really gives 3 potions even though they don't stack. */
    static List<ItemStack> toStacks(ItemSpec spec, Logger log) {
        ItemStack one = toItem(spec, log);
        if (one == null) return List.of();
        List<ItemStack> out = new ArrayList<>();
        int max = Math.max(1, one.getMaxStackSize());
        int left = Math.min(spec.amount(), max * 9); // never more than 9 slots for one entry
        while (left > 0) {
            ItemStack s = one.clone();
            s.setAmount(Math.min(left, max));
            out.add(s);
            left -= s.getAmount();
        }
        return out;
    }

    private static final Material[][] ARMOR = {
            {Material.DIAMOND_HELMET, Material.DIAMOND_CHESTPLATE, Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS},
            {Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE, Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS}};

    private static ItemStack armor(ArmorPiece piece) {
        ItemStack item = new ItemStack(ARMOR[piece.netherite() ? 1 : 0][piece.slot()]);
        boolean boots = piece.slot() == 3;
        item.addEnchantment(Enchantment.PROTECTION, piece.protection());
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
