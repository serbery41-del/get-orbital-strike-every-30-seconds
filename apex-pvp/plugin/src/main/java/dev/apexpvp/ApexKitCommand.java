package dev.apexpvp;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * /apexkit - player custom kits.
 *
 * create <name> [base] copies a gamemode kit into your library and loads it
 * into your inventory as the editor; rearrange freely, then /apexkit save
 * validates against the base gamemode's caps (egap removal, totem/gap/pearl/
 * wind caps from gamemodes.yml, splash pots max 12 per type, vanilla enchant
 * levels, mace Wind Burst I/II, armor locked to the base kit) and compacts.
 * Max kits per player: config max-custom-kits-per-player (default 10).
 */
public final class ApexKitCommand implements CommandExecutor, TabCompleter {

    private static final Pattern NAME_PATTERN = Pattern.compile("^[a-z0-9_.-]{1,32}$");

    private final ApexPvPPlugin plugin;

    public ApexKitCommand(ApexPvPPlugin plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------- dispatch

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("§c/apexkit can only be used in-game.");
            return true;
        }
        if (args.length == 0) {
            help(player);
            return true;
        }
        try {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "create" -> create(player, args);
                case "edit" -> edit(player, args);
                case "save" -> save(player, args);
                case "load" -> load(player, args);
                case "list" -> list(player);
                case "rename" -> rename(player, args);
                case "delete" -> delete(player, args);
                case "share" -> share(player, args);
                case "reset" -> reset(player, args);
                default -> help(player);
            }
        } catch (IOException ex) {
            player.sendMessage("§cKit storage error: " + ex.getMessage());
            plugin.getLogger().warning("apexkit error for " + player.getName() + ": " + ex);
        }
        return true;
    }

    // ------------------------------------------------------------- commands

    private void create(Player player, String[] args) throws IOException {
        if (args.length < 2) {
            player.sendMessage("§cUsage: /apexkit create <name> [base-gamemode]");
            return;
        }
        String name = validName(player, args[1]);
        if (name == null) {
            return;
        }
        if (exists(player.getUniqueId(), name)) {
            player.sendMessage("§cYou already have a kit named '" + name + "'. Use /apexkit edit or delete it first.");
            return;
        }
        if (names(player.getUniqueId()).size() >= maxKits()) {
            player.sendMessage("§cKit limit reached (" + maxKits() + "). Delete a kit first.");
            return;
        }
        String base = args.length > 2 ? args[2].toLowerCase(Locale.ROOT)
                : plugin.getConfig().getString("default-base-mode", "spear-mace");
        if (plugin.gameModes().mode(base) == null) {
            player.sendMessage("§cUnknown base gamemode '" + base + "'. Try /apexpvp list.");
            return;
        }
        Map<Integer, ItemStack> baseKit = plugin.loadGamemodeKit(base);
        if (baseKit.isEmpty()) {
            player.sendMessage("§cCould not load base kit '" + base + "'.");
            return;
        }
        KitLoader.writeKit(file(player.getUniqueId(), name), baseKit);
        Map<String, String> meta = meta(player.getUniqueId());
        meta.put(name, base);
        writeMeta(player.getUniqueId(), meta);
        KitLoader.apply(player, baseKit);
        player.sendMessage("§aCreated custom kit §f" + name + " §7(base: " + base + ")§a and loaded it as your editor.");
        player.sendMessage("§7Rearrange your inventory, then §f/apexkit save " + name + " §7to validate + store it.");
    }

    private void edit(Player player, String[] args) throws IOException {
        String name = kitArg(player, args);
        if (name == null) {
            return;
        }
        KitLoader.apply(player, read(player.getUniqueId(), name));
        player.sendMessage("§aEditing §f" + name + "§a - rearrange, then §f/apexkit save " + name + "§a.");
    }

    private void save(Player player, String[] args) throws IOException {
        String name = kitArg(player, args);
        if (name == null) {
            return;
        }
        String base = meta(player.getUniqueId()).get(name);
        GameModes.Mode rules = base != null ? plugin.gameModes().mode(base) : null;
        if (rules == null) {
            player.sendMessage("§cNo base gamemode recorded for '" + name + "'. Recreate it with /apexkit create.");
            return;
        }
        Map<Integer, ItemStack> baseKit = plugin.loadGamemodeKit(base);
        Map<Integer, ItemStack> kit = KitLoader.snapshot(player);
        List<String> fixes = sanitize(kit, rules, baseKit);
        KitLoader.writeKit(file(player.getUniqueId(), name), kit);
        player.sendMessage("§aSaved custom kit §f" + name + " §7(" + kit.size() + " slots, base: " + base + ")§a.");
        for (String fix : fixes) {
            player.sendMessage("§e- " + fix);
        }
        if (fixes.isEmpty()) {
            player.sendMessage("§7No fixes needed - already within caps.");
        }
    }

    private void load(Player player, String[] args) throws IOException {
        String name = kitArg(player, args);
        if (name == null) {
            return;
        }
        KitLoader.apply(player, read(player.getUniqueId(), name));
        player.sendMessage("§aLoaded custom kit §f" + name + "§a.");
    }

    private void list(Player player) throws IOException {
        List<String> names = names(player.getUniqueId());
        if (names.isEmpty()) {
            player.sendMessage("§7No custom kits yet. Start one with §f/apexkit create <name> [base]§7.");
            return;
        }
        Map<String, String> meta = meta(player.getUniqueId());
        player.sendMessage("§6§lYour custom kits§r §7(" + names.size() + "/" + maxKits() + ")");
        for (String name : names) {
            int slots = 0;
            try {
                slots = read(player.getUniqueId(), name).size();
            } catch (Exception ignored) {
                // unreadable file still listed below
            }
            player.sendMessage("§e" + name + " §7- base: " + meta.getOrDefault(name, "?") + " §8| slots: " + slots);
        }
    }

    private void rename(Player player, String[] args) throws IOException {
        if (args.length < 3) {
            player.sendMessage("§cUsage: /apexkit rename <old> <new>");
            return;
        }
        String oldName = kitArg(player, args, 1);
        String newName = validName(player, args[2]);
        if (oldName == null || newName == null) {
            return;
        }
        if (exists(player.getUniqueId(), newName)) {
            player.sendMessage("§cA kit named '" + newName + "' already exists.");
            return;
        }
        Files.move(file(player.getUniqueId(), oldName).toPath(), file(player.getUniqueId(), newName).toPath());
        Map<String, String> meta = meta(player.getUniqueId());
        String base = meta.remove(oldName);
        if (base != null) {
            meta.put(newName, base);
            writeMeta(player.getUniqueId(), meta);
        }
        player.sendMessage("§aRenamed §f" + oldName + " §a-> §f" + newName + "§a.");
    }

    private void delete(Player player, String[] args) throws IOException {
        String name = kitArg(player, args);
        if (name == null) {
            return;
        }
        Files.deleteIfExists(file(player.getUniqueId(), name).toPath());
        Map<String, String> meta = meta(player.getUniqueId());
        meta.remove(name);
        writeMeta(player.getUniqueId(), meta);
        player.sendMessage("§aDeleted custom kit §f" + name + "§a.");
    }

    private void share(Player player, String[] args) throws IOException {
        if (args.length < 3) {
            player.sendMessage("§cUsage: /apexkit share <name> <player>");
            return;
        }
        String name = kitArg(player, args);
        Player target = Bukkit.getPlayerExact(args[2]);
        if (name == null) {
            return;
        }
        if (target == null) {
            player.sendMessage("§cPlayer '" + args[2] + "' is not online.");
            return;
        }
        if (exists(target.getUniqueId(), name)) {
            player.sendMessage("§c" + target.getName() + " already has a kit named '" + name + "'.");
            return;
        }
        if (names(target.getUniqueId()).size() >= maxKits()) {
            player.sendMessage("§c" + target.getName() + " is at the custom-kit limit.");
            return;
        }
        Map<Integer, ItemStack> kit = read(player.getUniqueId(), name);
        KitLoader.writeKit(file(target.getUniqueId(), name), kit);
        Map<String, String> targetMeta = meta(target.getUniqueId());
        String base = meta(player.getUniqueId()).get(name);
        if (base != null) {
            targetMeta.put(name, base);
            writeMeta(target.getUniqueId(), targetMeta);
        }
        player.sendMessage("§aShared §f" + name + " §awith §f" + target.getName() + "§a.");
        target.sendMessage("§a" + player.getName() + " shared custom kit §f" + name + " §awith you. Load it with §f/apexkit load " + name + "§a.");
    }

    private void reset(Player player, String[] args) throws IOException {
        String name = kitArg(player, args);
        if (name == null) {
            return;
        }
        String base = meta(player.getUniqueId()).get(name);
        if (base == null || plugin.gameModes().mode(base) == null) {
            player.sendMessage("§cNo base gamemode recorded for '" + name + "'.");
            return;
        }
        Map<Integer, ItemStack> baseKit = plugin.loadGamemodeKit(base);
        KitLoader.writeKit(file(player.getUniqueId(), name), baseKit);
        KitLoader.apply(player, baseKit);
        player.sendMessage("§aReset §f" + name + " §ato the untouched §f" + base + " §akit layout.");
    }

    private void help(Player player) {
        player.sendMessage("§6§l/apexkit§r §7- player custom kits (caps: egap 0, base-mode totem cap, gap stack, pearls/wind caps, pots ≤12/type, mace Wind Burst)");
        player.sendMessage("§e/apexkit create <name> [base] §7- copy a gamemode kit into your editor");
        player.sendMessage("§e/apexkit edit <name> §7- load a kit back into your inventory to edit");
        player.sendMessage("§e/apexkit save <name> §7- validate (fixes reported) + store current inventory");
        player.sendMessage("§e/apexkit load <name> §7- equip a saved kit");
        player.sendMessage("§e/apexkit list | rename <old> <new> | delete <name> | share <name> <player> | reset <name>");
    }

    // -------------------------------------------------------------- storage

    private File dir(UUID uuid) {
        return new File(plugin.getDataFolder(), "custom-kits/" + uuid);
    }

    private File file(UUID uuid, String name) {
        return new File(dir(uuid), name + ".json");
    }

    private File metaFile(UUID uuid) {
        return new File(dir(uuid), "_meta.json");
    }

    private Map<String, String> meta(UUID uuid) {
        return KitLoader.readStringMap(metaFile(uuid));
    }

    private void writeMeta(UUID uuid, Map<String, String> meta) throws IOException {
        KitLoader.writeStringMap(metaFile(uuid), meta);
    }

    private boolean exists(UUID uuid, String name) {
        return file(uuid, name).exists();
    }

    private Map<Integer, ItemStack> read(UUID uuid, String name) throws IOException {
        return KitLoader.readKit(file(uuid, name));
    }

    private List<String> names(UUID uuid) {
        File dir = dir(uuid);
        if (!dir.exists()) {
            return new ArrayList<>();
        }
        List<String> out = new ArrayList<>();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json") && !n.equals("_meta.json"));
        if (files != null) {
            for (File f : files) {
                out.add(f.getName().substring(0, f.getName().length() - ".json".length()));
            }
        }
        Collections.sort(out);
        return out;
    }

    private int maxKits() {
        return Math.max(1, plugin.getConfig().getInt("max-custom-kits-per-player", 10));
    }

    // -------------------------------------------------------------- helpers

    private String validName(Player player, String raw) {
        String name = raw.toLowerCase(Locale.ROOT);
        if (!NAME_PATTERN.matcher(name).matches()) {
            player.sendMessage("§cInvalid kit name '" + raw + "' (use a-z 0-9 _ . - , max 32 chars).");
            return null;
        }
        return name;
    }

    private String kitArg(Player player, String[] args) {
        return kitArg(player, args, 1);
    }

    private String kitArg(Player player, String[] args, int index) {
        if (args.length <= index) {
            player.sendMessage("§cUsage: /apexkit " + args[0].toLowerCase(Locale.ROOT) + " <name>");
            return null;
        }
        String name = validName(player, args[index]);
        if (name == null) {
            return null;
        }
        if (!exists(player.getUniqueId(), name)) {
            player.sendMessage("§cNo custom kit named '" + name + "'. Your kits: /apexkit list");
            return null;
        }
        return name;
    }

    // -------------------------------------------------------------- sanitize

    /**
     * Enforce the base gamemode's caps on a snapshot (mutates the map).
     * Returns human-readable fix notes (empty when the kit was already legal).
     */
    static List<String> sanitize(Map<Integer, ItemStack> kit, GameModes.Mode rules,
                                 Map<Integer, ItemStack> baseKit) {
        List<String> fixes = new ArrayList<>();

        // no enchanted golden apples, anywhere
        boolean egap = false;
        for (Integer slot : new ArrayList<>(kit.keySet())) {
            if (kit.get(slot).getType() == Material.ENCHANTED_GOLDEN_APPLE) {
                kit.remove(slot);
                egap = true;
            }
        }
        if (egap) {
            fixes.add("removed enchanted golden apple(s)");
        }

        // drinkable potions become splash (all Apex modes are splash modes)
        boolean converted = false;
        for (ItemStack s : kit.values()) {
            if (s.getType() == Material.POTION) {
                s.setType(Material.SPLASH_POTION);
                converted = true;
            }
        }
        if (converted) {
            fixes.add("converted drinkable potion(s) to splash");
        }

        trimMaterial(kit, Material.TOTEM_OF_UNDYING, rules.totemCap(), fixes,
                "totems trimmed to base cap " + rules.totemCap());
        trimMaterial(kit, Material.GOLDEN_APPLE, rules.gapCap(), fixes,
                "golden apples trimmed to one stack (" + rules.gapCap() + ")");
        trimMaterial(kit, Material.ENDER_PEARL, rules.pearlCap(), fixes,
                "ender pearls trimmed to " + rules.pearlCap());
        trimMaterial(kit, Material.WIND_CHARGE, rules.windCap(), fixes,
                "wind charges trimmed to " + rules.windCap());

        // splash potion types: max 12 each
        Map<PotionType, Integer> potionCounts = new HashMap<>();
        for (ItemStack s : kit.values()) {
            ItemMeta m = s.getItemMeta();
            if (m instanceof PotionMeta pm && pm.getBasePotionType() != null) {
                potionCounts.merge(pm.getBasePotionType(), s.getAmount(), Integer::sum);
            }
        }
        for (Map.Entry<PotionType, Integer> e : potionCounts.entrySet()) {
            if (e.getValue() > 12) {
                trimPotionType(kit, e.getKey(), 12);
                fixes.add(e.getKey().name().toLowerCase(Locale.ROOT) + " trimmed to 12 splash");
            }
        }

        // vanilla enchant levels, no curses, mace Wind Burst I/II
        for (ItemStack s : kit.values()) {
            fixEnchants(s, fixes);
        }

        // armor is locked to the base gamemode kit
        boolean armorRestored = false;
        for (int slot = 36; slot <= 39; slot++) {
            ItemStack want = baseKit.get(slot);
            if (want == null) {
                continue;
            }
            ItemStack cur = kit.get(slot);
            if (cur == null || !cur.isSimilar(want)) {
                kit.put(slot, want.clone());
                armorRestored = true;
            }
        }
        if (armorRestored) {
            fixes.add("armor restored to base gamemode (armor is locked)");
        }

        kit.values().removeIf(s -> s == null || s.getType() == Material.AIR || s.getAmount() <= 0);
        KitLoader.compact(kit);
        return fixes;
    }

    private static void trimMaterial(Map<Integer, ItemStack> kit, Material type, int cap,
                                     List<String> fixes, String note) {
        int total = 0;
        for (ItemStack s : kit.values()) {
            if (s.getType() == type) {
                total += s.getAmount();
            }
        }
        int excess = total - cap;
        if (excess <= 0) {
            return;
        }
        List<Integer> slots = new ArrayList<>(kit.keySet());
        Collections.sort(slots, Collections.reverseOrder());
        for (int slot : slots) {
            if (excess <= 0) {
                break;
            }
            ItemStack s = kit.get(slot);
            if (s.getType() != type) {
                continue;
            }
            if (s.getAmount() <= excess) {
                excess -= s.getAmount();
                kit.remove(slot);
            } else {
                s.setAmount(s.getAmount() - excess);
                excess = 0;
            }
        }
        fixes.add(note);
    }

    private static void trimPotionType(Map<Integer, ItemStack> kit, PotionType potionType, int cap) {
        int total = 0;
        for (ItemStack s : kit.values()) {
            ItemMeta m = s.getItemMeta();
            if (m instanceof PotionMeta pm && pm.getBasePotionType() == potionType) {
                total += s.getAmount();
            }
        }
        int excess = total - cap;
        if (excess <= 0) {
            return;
        }
        List<Integer> slots = new ArrayList<>(kit.keySet());
        Collections.sort(slots, Collections.reverseOrder());
        for (int slot : slots) {
            if (excess <= 0) {
                break;
            }
            ItemStack s = kit.get(slot);
            ItemMeta m = s.getItemMeta();
            if (!(m instanceof PotionMeta pm) || pm.getBasePotionType() != potionType) {
                continue;
            }
            if (s.getAmount() <= excess) {
                excess -= s.getAmount();
                kit.remove(slot);
            } else {
                s.setAmount(s.getAmount() - excess);
                excess = 0;
            }
        }
    }

    private static void fixEnchants(ItemStack stack, List<String> fixes) {
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return;
        }
        boolean changed = false;
        if (meta instanceof EnchantmentStorageMeta stored) {
            for (Enchantment e : new ArrayList<>(stored.getStoredEnchants().keySet())) {
                if (e == Enchantment.VANISHING_CURSE || e == Enchantment.BINDING_CURSE) {
                    stored.removeStoredEnchant(e);
                    changed = true;
                    addFix(fixes, "removed cursed enchantment(s)");
                } else if (e.getMaxLevel() > 0 && stored.getStoredEnchantLevel(e) > e.getMaxLevel()) {
                    stored.addStoredEnchant(e, e.getMaxLevel(), true);
                    changed = true;
                    addFix(fixes, "clamped over-max enchantments to vanilla levels");
                }
            }
            if (changed) {
                stack.setItemMeta(stored);
            }
            return;
        }
        for (Enchantment e : new ArrayList<>(meta.getEnchants().keySet())) {
            if (e == Enchantment.VANISHING_CURSE || e == Enchantment.BINDING_CURSE) {
                meta.removeEnchant(e);
                changed = true;
                addFix(fixes, "removed cursed enchantment(s)");
            } else if (e.getMaxLevel() > 0 && meta.getEnchantLevel(e) > e.getMaxLevel()) {
                meta.addEnchant(e, e.getMaxLevel(), true);
                changed = true;
                addFix(fixes, "clamped over-max enchantments to vanilla levels");
            }
        }
        if (stack.getType() == Material.MACE) {
            int wb = meta.getEnchantLevel(Enchantment.WIND_BURST);
            if (wb == 0) {
                meta.addEnchant(Enchantment.WIND_BURST,
                        meta.hasEnchant(Enchantment.DENSITY) ? 2 : 1, true);
                changed = true;
                addFix(fixes, "added Wind Burst to mace (I or II)");
            } else if (wb > 2) {
                meta.addEnchant(Enchantment.WIND_BURST, 2, true);
                changed = true;
                addFix(fixes, "clamped mace Wind Burst to II");
            }
        }
        if (changed) {
            stack.setItemMeta(meta);
        }
    }

    private static void addFix(List<String> fixes, String note) {
        if (!fixes.contains(note)) {
            fixes.add(note);
        }
    }

    // -------------------------------------------------------------- tab help

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!(sender instanceof Player player)) {
            return out;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        if (args.length == 1) {
            for (String s : List.of("create", "edit", "save", "load", "list", "rename", "delete", "share", "reset", "help")) {
                if (s.startsWith(sub)) out.add(s);
            }
        } else if (args.length == 2 && sub.equals("create")) {
            // kit name: free text, no completion
        } else if (args.length == 2 && List.of("edit", "save", "load", "delete", "share", "reset", "rename").contains(sub)) {
            for (String n : names(player.getUniqueId())) {
                if (n.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(n);
            }
        } else if (args.length == 3 && sub.equals("create")) {
            for (String id : plugin.gameModes().modeIds()) {
                if (id.startsWith(args[2].toLowerCase(Locale.ROOT))) out.add(id);
            }
        } else if (args.length == 3 && sub.equals("share")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))) out.add(p.getName());
            }
        }
        return out;
    }
}
