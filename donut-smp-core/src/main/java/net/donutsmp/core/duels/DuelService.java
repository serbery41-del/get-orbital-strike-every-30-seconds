package net.donutsmp.core.duels;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import net.donutsmp.core.economy.ClaimService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.NamespacedKey;
import io.papermc.paper.registry.RegistryAccess;
import org.bukkit.scheduler.BukkitTask;

/**
 * Own-loot and kit duels with escrowed wagers and ELO. Inventories are snapshotted (Base64) before the
 * fight and persisted to {@code active_duels}, so a crash mid-duel recovers items into the Claim Vault
 * instead of losing them. Arenas are disposable slots in the overworld (bedrock underlay, snapshot
 * rollback of every touched block).
 */
public final class DuelService implements Listener {
    public enum Mode {
        OWN_KEEP("Own Loot (Keep Inventory)", false, false),
        OWN_RISK("Own Loot (Risk Loot)", true, false),
        CRYSTAL_KIT("Standard Crystal Kit", false, true),
        POT_KIT("Netherite Pot Kit", false, true),
        ELYTRA_MACE_KIT("Elytra Mace Kit", false, true);

        public final String label;
        public final boolean riskLoot;
        public final boolean kitMode;

        Mode(String label, boolean riskLoot, boolean kitMode) {
            this.label = label;
            this.riskLoot = riskLoot;
            this.kitMode = kitMode;
        }
    }

    private enum Style { FLAT, PIT, RUINS }

    private record DuelRequest(UUID challenger, Mode mode, long wagerCents, Style style, long expiresAt) {}

    private static final class Session {
        long dbId;
        UUID a, b;
        Mode mode;
        Style style;
        long wager;
        int slot;
        boolean fighting;
        boolean ended;
        long startedAtMs;
        String snapA, snapB;
        String effectsA, effectsB;
        Location preA, preB;
        Map<Long, BlockData> snapshot = new HashMap<>();
        BukkitTask countdownTask;
    }

    private static final long SLOT_X = 100000L;
    private static final long SLOT_SPACING = 256L;
    private static final int FLOOR_Y = 64;

    private final DonutSMPCore plugin;
    private final Map<UUID, DuelRequest> requestsByTarget = new ConcurrentHashMap<>();
    private final Map<UUID, Session> byPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Session> pendingRespawnRestore = new ConcurrentHashMap<>();
    private final Set<Integer> usedSlots = new HashSet<>();

    public DuelService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    public boolean inDuel(UUID id) { return byPlayer.containsKey(id); }

    // ---------------------------------------------------------------- serialization

    private static String[] capture41(Player p) {
        ItemStack[] all = new ItemStack[41];
        ItemStack[] storage = p.getInventory().getStorageContents();
        for (int i = 0; i < 36 && i < storage.length; i++) all[i] = storage[i];
        ItemStack[] armor = p.getInventory().getArmorContents();
        for (int i = 0; i < 4 && i < armor.length; i++) all[36 + i] = armor[i];
        all[40] = p.getInventory().getItemInOffHand();
        String encoded = Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(all));
        return new String[]{encoded};
    }

    private static ItemStack[] decode41(String raw) {
        if (raw == null || raw.isBlank()) return new ItemStack[41];
        try {
            ItemStack[] items = ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(raw));
            ItemStack[] out = new ItemStack[41];
            System.arraycopy(items, 0, out, 0, Math.min(41, items.length));
            return out;
        } catch (RuntimeException e) {
            return new ItemStack[41];
        }
    }

    private static String captureEffects(Player p) {
        StringBuilder sb = new StringBuilder();
        for (PotionEffect e : p.getActivePotionEffects()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getType().getKey()).append(':').append(e.getAmplifier()).append(':').append(e.getDuration());
        }
        return sb.toString();
    }

    private static List<PotionEffect> decodeEffects(String raw) {
        List<PotionEffect> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) return out;
        for (String part : raw.split(";")) {
            String[] bits = part.split(":");
            if (bits.length < 3) continue;
            try {
                PotionEffectType type = org.bukkit.Registry.POTION_EFFECT_TYPE.get(NamespacedKey.fromString(bits[0]));
                if (type == null) continue;
                out.add(new PotionEffect(type, Integer.parseInt(bits[2]), Integer.parseInt(bits[1]), false, false, true));
            } catch (RuntimeException ignored) {}
        }
        return out;
    }

    private void applySnapshot(Player p, String snapRaw, String effectsRaw) {
        ItemStack[] all = decode41(snapRaw);
        p.getInventory().clear();
        ItemStack[] storage = new ItemStack[36];
        System.arraycopy(all, 0, storage, 0, 36);
        p.getInventory().setStorageContents(storage);
        ItemStack[] armor = {all[36], all[37], all[38], all[39]};
        p.getInventory().setArmorContents(armor);
        p.getInventory().setItemInOffHand(all[40]);
        for (PotionEffect e : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(e.getType());
        for (PotionEffect e : decodeEffects(effectsRaw)) p.addPotionEffect(e);
    }

    private void clearInventory(Player p) {
        p.getInventory().clear();
        p.getInventory().setArmorContents(new ItemStack[4]);
        p.getInventory().setItemInOffHand(null);
        for (PotionEffect e : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(e.getType());
    }

    private void resetVitals(Player p) {
        double max = Math.max(1.0, p.getMaxHealth());
        p.setHealth(max);
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setFireTicks(0);
        p.setFallDistance(0f);
        p.setLevel(0);
        p.setExp(0f);
    }

    // ---------------------------------------------------------------- kits

    private static Enchantment ench(String key) {
        try {
            return RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(NamespacedKey.minecraft(key));
        } catch (Throwable t) {
            return null;
        }
    }

    private static ItemStack enchItem(Material material, int amount, Object... enchants) {
        ItemStack item = new ItemStack(material, amount);
        for (int i = 0; i + 1 < enchants.length; i += 2) {
            Enchantment e = ench(String.valueOf(enchants[i]));
            if (e != null) item.addUnsafeEnchantment(e, ((Number) enchants[i + 1]).intValue());
        }
        return item;
    }

    private static ItemStack potion(Material type, org.bukkit.potion.PotionType potionType, int amount) {
        ItemStack item = new ItemStack(type, amount);
        if (item.getItemMeta() instanceof PotionMeta meta) {
            meta.setBasePotionType(potionType);
            item.setItemMeta(meta);
        }
        return item;
    }

    private record KitGear(ItemStack[] storage, ItemStack[] armor) {}

    private KitGear buildKit(Mode mode) {
        List<ItemStack> storage = new ArrayList<>();
        ItemStack[] armor = new ItemStack[4]; // boots, legs, chest, helmet
        switch (mode) {
            case CRYSTAL_KIT -> {
                armor[0] = enchItem(Material.NETHERITE_BOOTS, 1, "protection", 4, "unbreaking", 3, "mending", 1, "feather_falling", 4);
                armor[1] = enchItem(Material.NETHERITE_LEGGINGS, 1, "protection", 4, "unbreaking", 3, "mending", 1);
                armor[2] = enchItem(Material.NETHERITE_CHESTPLATE, 1, "protection", 4, "unbreaking", 3, "mending", 1);
                armor[3] = enchItem(Material.NETHERITE_HELMET, 1, "protection", 4, "unbreaking", 3, "mending", 1, "respiration", 3);
                storage.add(enchItem(Material.NETHERITE_SWORD, 1, "sharpness", 5, "unbreaking", 3, "mending", 1));
                storage.add(new ItemStack(Material.ENDER_PEARL, 16));
                storage.add(new ItemStack(Material.GOLDEN_APPLE, 32));
                storage.add(new ItemStack(Material.END_CRYSTAL, 32));
                storage.add(new ItemStack(Material.OBSIDIAN, 64));
                storage.add(new ItemStack(Material.COBWEB, 16));
                storage.add(new ItemStack(Material.TOTEM_OF_UNDYING, 2));
                storage.add(new ItemStack(Material.WATER_BUCKET, 4));
                storage.add(new ItemStack(Material.COOKED_BEEF, 64));
                storage.add(enchItem(Material.BOW, 1, "power", 5, "flame", 1, "unbreaking", 3));
                storage.add(new ItemStack(Material.SPECTRAL_ARROW, 32));
                storage.add(new ItemStack(Material.SHIELD));
            }
            case POT_KIT -> {
                armor[0] = enchItem(Material.NETHERITE_BOOTS, 1, "protection", 4, "unbreaking", 3, "mending", 1, "feather_falling", 4);
                armor[1] = enchItem(Material.NETHERITE_LEGGINGS, 1, "protection", 4, "unbreaking", 3, "mending", 1);
                armor[2] = enchItem(Material.NETHERITE_CHESTPLATE, 1, "protection", 4, "unbreaking", 3, "mending", 1);
                armor[3] = enchItem(Material.NETHERITE_HELMET, 1, "protection", 4, "unbreaking", 3, "mending", 1, "respiration", 3);
                storage.add(enchItem(Material.NETHERITE_SWORD, 1, "sharpness", 5, "unbreaking", 3, "mending", 1));
                for (int i = 0; i < 18; i++) storage.add(potion(Material.SPLASH_POTION, org.bukkit.potion.PotionType.HEALING, 1));
                for (int i = 0; i < 4; i++) storage.add(potion(Material.SPLASH_POTION, org.bukkit.potion.PotionType.SWIFTNESS, 1));
                storage.add(potion(Material.SPLASH_POTION, org.bukkit.potion.PotionType.STRENGTH, 1));
                storage.add(new ItemStack(Material.GOLDEN_APPLE, 16));
                storage.add(new ItemStack(Material.ENDER_PEARL, 8));
                storage.add(new ItemStack(Material.TOTEM_OF_UNDYING, 1));
                storage.add(new ItemStack(Material.MILK_BUCKET, 2));
                storage.add(new ItemStack(Material.COBBLESTONE, 64));
                storage.add(new ItemStack(Material.SHIELD));
            }
            case ELYTRA_MACE_KIT -> {
                armor[0] = enchItem(Material.NETHERITE_BOOTS, 1, "protection", 4, "unbreaking", 3, "mending", 1, "feather_falling", 4);
                armor[1] = enchItem(Material.NETHERITE_LEGGINGS, 1, "protection", 4, "unbreaking", 3, "mending", 1);
                armor[2] = new ItemStack(Material.ELYTRA);
                armor[3] = enchItem(Material.NETHERITE_HELMET, 1, "protection", 4, "unbreaking", 3, "mending", 1, "respiration", 3);
                storage.add(enchItem(Material.MACE, 1, "breach", 4, "density", 5));
                storage.add(new ItemStack(Material.WIND_CHARGE, 64));
                storage.add(new ItemStack(Material.FIREWORK_ROCKET, 32));
                storage.add(new ItemStack(Material.GOLDEN_APPLE, 32));
                storage.add(new ItemStack(Material.ENDER_PEARL, 16));
                storage.add(new ItemStack(Material.TOTEM_OF_UNDYING, 2));
                storage.add(new ItemStack(Material.COBBLESTONE, 64));
                storage.add(new ItemStack(Material.WATER_BUCKET, 2));
                storage.add(new ItemStack(Material.SHIELD));
                storage.add(new ItemStack(Material.COOKED_BEEF, 64));
            }
            default -> {}
        }
        ItemStack[] storageArr = new ItemStack[36];
        for (int i = 0; i < Math.min(36, storage.size()); i++) storageArr[i] = storage.get(i);
        return new KitGear(storageArr, armor);
    }

    // ---------------------------------------------------------------- arena

    private World arenaWorld() {
        return Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NORMAL).findFirst()
            .orElse(Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0));
    }

    private static long blockKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFFL);
    }

    private void setTracked(Session s, World world, int x, int y, int z, BlockData data) {
        Block block = world.getBlockAt(x, y, z);
        s.snapshot.putIfAbsent(blockKey(x, y, z), block.getBlockData());
        block.setBlockData(data, false);
    }

    private void buildArena(Session s) {
        World world = arenaWorld();
        if (world == null) return;
        int cx = (int) (SLOT_X + s.slot * SLOT_SPACING);
        int cz = 0;
        BlockData bedrock = Bukkit.createBlockData(Material.BEDROCK);
        BlockData floor = Bukkit.createBlockData(s.style == Style.PIT ? Material.OBSIDIAN : Material.STONE);
        BlockData floorAlt = Bukkit.createBlockData(s.style == Style.RUINS ? Material.OBSIDIAN : Material.STONE_BRICKS);
        BlockData wall = Bukkit.createBlockData(Material.OBSIDIAN);
        int half = 14;
        for (int x = cx - half; x <= cx + half; x++) {
            for (int z = cz - half; z <= cz + half; z++) {
                setTracked(s, world, x, FLOOR_Y - 1, z, bedrock);
                setTracked(s, world, x, FLOOR_Y, z, ((x + z) & 1) == 0 ? floor : floorAlt);
            }
        }
        int wallHeight = s.style == Style.PIT ? 6 : 3;
        for (int x = cx - half; x <= cx + half; x++) {
            for (int z = cz - half; z <= cz + half; z++) {
                if (Math.abs(x - cx) == half || Math.abs(z - cz) == half) {
                    for (int y = FLOOR_Y + 1; y <= FLOOR_Y + wallHeight; y++) setTracked(s, world, x, y, z, wall);
                }
            }
        }
        if (s.style == Style.RUINS) {
            int[][] pillars = {{-8, -8}, {8, -8}, {-8, 8}, {8, 8}, {0, -10}, {0, 10}};
            for (int[] pillar : pillars) {
                for (int y = FLOOR_Y + 1; y <= FLOOR_Y + 5; y++) setTracked(s, world, cx + pillar[0], y, cz + pillar[1], wall);
            }
        }
        // clear entities inside (drops from previous fights etc.)
        world.getNearbyEntities(new Location(world, cx, FLOOR_Y + 1, cz), half + 1, 10, half + 1, e -> !(e instanceof Player))
            .forEach(Entity::remove);
    }

    private void restoreArena(Session s) {
        World world = arenaWorld();
        if (world == null) return;
        for (Map.Entry<Long, BlockData> entry : s.snapshot.entrySet()) {
            long key = entry.getKey();
            int x = (int) (key >> 38) << 6 >> 6;
            int z = (int) ((key << 26) >> 38) << 6 >> 6;
            int y = (int) (key & 0xFFFL);
            if (y > 2047) y -= 4096;
            world.getBlockAt(x, y, z).setBlockData(entry.getValue(), false);
        }
        s.snapshot.clear();
    }

    private int allocateSlot() {
        synchronized (usedSlots) {
            for (int i = 0; i < 64; i++) if (!usedSlots.contains(i)) { usedSlots.add(i); return i; }
        }
        return -1;
    }

    private void freeSlot(int slot) {
        synchronized (usedSlots) { usedSlots.remove(slot); }
    }

    private Location spawnOf(Session s, boolean first) {
        World world = arenaWorld();
        int cx = (int) (SLOT_X + s.slot * SLOT_SPACING);
        return new Location(world, first ? cx - 10 : cx + 10, FLOOR_Y + 1, 0.5, first ? 90f : -90f, 0f);
    }

    // ---------------------------------------------------------------- challenge flow

    public void command(Player p, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("surrender")) {
            surrender(p);
            return;
        }
        openChallenge(p, args.length >= 1 ? args[0] : "", null);
    }

    private List<SingleOptionDialogInput.OptionEntry> modeOptions(Mode selected) {
        List<SingleOptionDialogInput.OptionEntry> opts = new ArrayList<>();
        for (Mode m : Mode.values()) opts.add(SingleOptionDialogInput.OptionEntry.create(m.name().toLowerCase(Locale.ROOT), Messages.mm("<white>" + m.label + "</white>"), m == selected));
        return opts;
    }

    private List<SingleOptionDialogInput.OptionEntry> styleOptions(String selected) {
        return List.of(
            SingleOptionDialogInput.OptionEntry.create("random", Messages.mm("<white>Random arena</white>"), "random".equals(selected)),
            SingleOptionDialogInput.OptionEntry.create("flat", Messages.mm("<white>Flat</white>"), "flat".equals(selected)),
            SingleOptionDialogInput.OptionEntry.create("pit", Messages.mm("<white>Obsidian Pit</white>"), "pit".equals(selected)),
            SingleOptionDialogInput.OptionEntry.create("ruins", Messages.mm("<white>Ruins</white>"), "ruins".equals(selected)));
    }

    public void openChallenge(Player p, String targetPreset, String error) {
        Dialogs d = plugin.dialogues().dialogs();
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        body.add(Dialogs.text("<gray>Challenge a player. Wagers are escrowed from both fighters; the winner takes the pot. Own-loot duels snapshot inventories before teleporting.</gray>"));
        List<DialogInput> inputs = List.of(
            DialogInput.text("player", Messages.mm("<gray>Opponent name</gray>")).width(Dialogs.WIDE).maxLength(16).initial(targetPreset == null ? "" : targetPreset).build(),
            DialogInput.singleOption("mode", Messages.mm("<gray>Mode</gray>"), modeOptions(Mode.OWN_KEEP)).width(Dialogs.WIDE).build(),
            DialogInput.text("wager", Messages.mm("<gray>Wager ($) — 0 for none</gray>")).width(Dialogs.WIDE).maxLength(24).initial("0").build(),
            DialogInput.singleOption("arena", Messages.mm("<gray>Arena</gray>"), styleOptions("random")).width(Dialogs.WIDE).build());
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = List.of(d.button(p, Messages.mm("<" + Messages.PINK + "><bold>Send challenge</bold></" + Messages.PINK + ">"), null, Dialogs.W, (pl, v) -> {
            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
            String targetName = v.getText("player") == null ? "" : v.getText("player").trim();
            Player target = Bukkit.getPlayerExact(targetName);
            if (target == null || !target.isOnline() || target.equals(pl) || inDuel(target.getUniqueId()) || inDuel(pl.getUniqueId())) {
                String msg = "Opponent unavailable (offline, yourself, or already in a duel).";
                plugin.dialogues().error(pl, msg);
                openChallenge(pl, targetName, msg);
                return;
            }
            Mode mode;
            try { mode = Mode.valueOf(v.getText("mode").toUpperCase(Locale.ROOT)); } catch (Exception e) { mode = Mode.OWN_KEEP; }
            long wager;
            try {
                String wagerText = v.getText("wager");
                wager = wagerText == null || wagerText.isBlank() || wagerText.equals("0") ? 0 : Messages.parseMoney(wagerText);
                if (wager < 0) throw new IllegalArgumentException("Wager can't be negative.");
            } catch (IllegalArgumentException e) {
                plugin.dialogues().error(pl, e.getMessage());
                openChallenge(pl, targetName, e.getMessage());
                return;
            }
            String styleText = v.getText("arena") == null ? "random" : v.getText("arena");
            Style style = switch (styleText) {
                case "flat" -> Style.FLAT;
                case "pit" -> Style.PIT;
                case "ruins" -> Style.RUINS;
                default -> Style.values()[(int) (Math.random() * Style.values().length)];
            };
            UUID challenger = pl.getUniqueId();
            UUID targetId = target.getUniqueId();
            plugin.async(() -> {
                if (wager > 0 && !plugin.economy().debit(challenger, wager, "duel_wager_escrow", targetName)) {
                    plugin.onPlayer(pl, () -> {
                        String msg = "Not enough money for that wager.";
                        plugin.dialogues().error(pl, msg);
                        openChallenge(pl, targetName, msg);
                    });
                    return;
                }
                requestsByTarget.put(targetId, new DuelRequest(challenger, mode, wager, style, System.currentTimeMillis() + 60000));
                plugin.onPlayer(pl, () -> {
                    if (!pl.isOnline()) return;
                    pl.closeDialog();
                    Messages.send(pl, "<gray>Challenge sent to <white>" + targetName + "</white>" + (wager > 0 ? " — wager escrowed: <white>" + Messages.money(wager) + "</white>" : "") + ".</gray>");
                    openAccept(target, pl, mode, wager);
                });
            });
        }));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Duel challenge</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    private void openAccept(Player target, Player challenger, Mode mode, long wagerCents) {
        Dialogs d = plugin.dialogues().dialogs();
        List<DialogBody> body = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        sb.append("<white>").append(challenger.getName()).append("</white><gray> challenges you.</gray>\n");
        sb.append("<gray>Mode</gray> <white>").append(mode.label).append("</white>\n");
        if (wagerCents > 0) sb.append("<gray>Wager</gray> <").append(Messages.GREEN).append(">").append(Messages.money(wagerCents)).append("</").append(Messages.GREEN).append("> <gray>each — winner takes the pot.</gray>\n");
        if (mode == Mode.OWN_RISK) sb.append("<").append(Messages.RED).append("><bold>RISK LOOT: if you lose, your entire inventory goes to ").append(challenger.getName()).append("!</bold></").append(Messages.RED).append(">");
        else if (mode == Mode.OWN_KEEP) sb.append("<gray>Your inventory is snapshotted and restored after the fight either way.</gray>");
        else sb.append("<gray>Kit duels: your own inventory is snapshotted and restored after the fight.</gray>");
        body.add(Dialogs.text(sb.toString()));
        UUID token = plugin.dialogues().freshToken(target.getUniqueId());
        List<ActionButton> buttons = List.of(
            d.button(target, Messages.mm("<" + Messages.GREEN + "><bold>Accept duel</bold></" + Messages.GREEN + ">"), null, Dialogs.W, (pl, v) -> {
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This challenge has expired."); return; }
                DuelRequest req = requestsByTarget.remove(pl.getUniqueId());
                if (req == null || System.currentTimeMillis() > req.expiresAt()) {
                    refundRequest(req, challenger.getUniqueId());
                    plugin.dialogues().error(pl, "That challenge has expired.");
                    return;
                }
                acceptDuel(pl, challenger, req);
            }),
            d.button(target, Messages.mm("<" + Messages.RED + ">Decline</" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> {
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This challenge has expired."); return; }
                DuelRequest req = requestsByTarget.remove(pl.getUniqueId());
                refundRequest(req, challenger.getUniqueId());
                pl.closeDialog();
                Messages.send(pl, "<gray>Challenge declined.</gray>");
                if (challenger.isOnline()) Messages.send(challenger, "<gray><white>" + pl.getName() + "</white> declined your duel.</gray>");
            }));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Duel challenge</bold></" + Messages.PINK + ">"), body,
            List.<DialogInput>of(), buttons, 2, d.close(target));
        plugin.dialogues().open(target, dialog);
        Messages.send(target, "<" + Messages.PINK + "><bold>" + challenger.getName() + "</bold></" + Messages.PINK + "> <gray>challenged you to a duel — check the dialog!</gray>");
        target.playSound(target.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.3f);
    }

    private void refundRequest(DuelRequest req, UUID challengerId) {
        if (req == null || req.wagerCents() <= 0) return;
        plugin.async(() -> plugin.economy().credit(challengerId, req.wagerCents(), "duel_wager_refund", null));
    }

    private void acceptDuel(Player target, Player challenger, DuelRequest req) {
        long wager = req.wagerCents();
        plugin.async(() -> {
            if (wager > 0 && !plugin.economy().debit(target.getUniqueId(), wager, "duel_wager_escrow", challenger.getName())) {
                plugin.economy().credit(challenger.getUniqueId(), wager, "duel_wager_refund", null);
                plugin.onPlayer(target, () -> plugin.dialogues().error(target, "Not enough money for the wager — challenge cancelled and refunded."));
                plugin.onPlayer(challenger, () -> Messages.send(challenger, "<" + Messages.RED + ">" + target.getName() + " couldn't cover the wager — refunded.</" + Messages.RED + ">"));
                return;
            }
            plugin.onPlayer(target, () -> startDuel(challenger, target, req));
            plugin.onPlayer(challenger, () -> { if (challenger.isOnline()) startDuelOnce(challenger, target, req); });
        });
    }

    private boolean startOnceGuard;
    private synchronized boolean claimStart() {
        if (startOnceGuard) return false;
        startOnceGuard = true;
        return true;
    }

    private void startDuelOnce(Player challenger, Player target, DuelRequest req) {
        if (!claimStart()) return;
        startDuel(challenger, target, req);
    }

    private void startDuel(Player challenger, Player target, DuelRequest req) {
        if (!challenger.isOnline() || !target.isOnline()) {
            refundRequest(req, challenger.getUniqueId());
            return;
        }
        if (inDuel(challenger.getUniqueId()) || inDuel(target.getUniqueId())) {
            refundRequest(req, challenger.getUniqueId());
            Messages.send(challenger, "<" + Messages.RED + ">A duel couldn't start (already fighting?) — wager refunded.</" + Messages.RED + ">");
            return;
        }
        int slot = allocateSlot();
        if (slot < 0) {
            refundRequest(req, challenger.getUniqueId());
            Messages.send(challenger, "<" + Messages.RED + ">No free arenas right now — wager refunded.</" + Messages.RED + ">");
            return;
        }
        Session s = new Session();
        s.a = challenger.getUniqueId();
        s.b = target.getUniqueId();
        s.mode = req.mode();
        s.style = req.style();
        s.wager = req.wagerCents();
        s.slot = slot;
        s.startedAtMs = System.currentTimeMillis();
        s.preA = challenger.getLocation().clone();
        s.preB = target.getLocation().clone();
        // snapshot FIRST (all modes) and persist for crash recovery
        s.snapA = capture41(challenger)[0];
        s.snapB = capture41(target)[0];
        s.effectsA = captureEffects(challenger);
        s.effectsB = captureEffects(target);
        buildArena(s);
        byPlayer.put(s.a, s);
        byPlayer.put(s.b, s);
        plugin.async(() -> {
            try {
                s.dbId = plugin.db().tx(c -> {
                    try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO active_duels (player_a, player_b, mode, wager, snapshot_a, snapshot_b, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)", PreparedStatement.RETURN_GENERATED_KEYS)) {
                        ps.setString(1, s.a.toString());
                        ps.setString(2, s.b.toString());
                        ps.setString(3, s.mode.name());
                        ps.setLong(4, s.wager);
                        ps.setString(5, s.snapA);
                        ps.setString(6, s.snapB);
                        ps.setLong(7, s.startedAtMs);
                        ps.executeUpdate();
                        try (ResultSet keys = ps.getGeneratedKeys()) { return keys.next() ? keys.getLong(1) : 0L; }
                    }
                });
            } catch (SQLException e) {
                plugin.getLogger().warning("active_duels insert failed: " + e.getMessage());
            }
        });
        // prepare fighters
        prepareFighter(challenger, s, true);
        prepareFighter(target, s, false);
        challenger.teleport(spawnOf(s, true));
        target.teleport(spawnOf(s, false));
        Title.Times times = Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(800), Duration.ofMillis(200));
        s.countdownTask = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            int stage = 3540;
            @Override public void run() {
                if (s.ended) { Bukkit.getScheduler().cancelTask(stage == 3540 ? -1 : stage); return; }
                if (stage == 3540) {
                    // first run marker replaced below
                }
            }
        }, 1L, 20L);
        s.countdownTask.cancel();
        final int[] count = {3};
        s.countdownTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (s.ended) return;
            if (count[0] > 0) {
                for (Player pl : new Player[]{Bukkit.getPlayer(s.a), Bukkit.getPlayer(s.b)}) {
                    if (pl != null && pl.isOnline()) {
                        pl.showTitle(Title.title(Messages.mm("<" + Messages.PINK + "><bold>" + count[0] + "</bold></" + Messages.PINK + ">"), Messages.mm("<gray>" + s.mode.label + "</gray>"), times));
                        pl.playSound(pl.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.2f);
                    }
                }
                count[0]--;
            } else {
                s.fighting = true;
                for (Player pl : new Player[]{Bukkit.getPlayer(s.a), Bukkit.getPlayer(s.b)}) {
                    if (pl != null && pl.isOnline()) {
                        pl.setInvulnerable(false);
                        pl.showTitle(Title.title(Messages.mm("<" + Messages.GREEN + "><bold>FIGHT!</bold></" + Messages.GREEN + ">"), Messages.mm("<gray>First to fall loses</gray>"), times));
                        pl.playSound(pl.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.6f, 1.2f);
                    }
                }
                if (s.countdownTask != null) s.countdownTask.cancel();
            }
        }, 1L, 20L);
        plugin.redis().publish("duel_start", challenger.getName() + " vs " + target.getName() + " " + s.mode.name());
    }

    private void prepareFighter(Player p, Session s, boolean first) {
        String snap = first ? s.snapA : s.snapB;
        if (s.mode.kitMode) {
            clearInventory(p);
            KitGear kit = buildKit(s.mode);
            p.getInventory().setStorageContents(kit.storage());
            p.getInventory().setArmorContents(kit.armor());
            p.getInventory().setItemInOffHand(null);
        }
        // own-loot modes keep whatever they brought (already snapshotted)
        resetVitals(p);
        p.setInvulnerable(true);
        p.closeInventory();
    }

    // ---------------------------------------------------------------- endings

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        Session s = byPlayer.get(e.getEntity().getUniqueId());
        if (s == null || s.ended) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        UUID winner = e.getEntity().getUniqueId().equals(s.a) ? s.b : s.a;
        endDuel(s, winner, "death");
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Session s = pendingRespawnRestore.remove(e.getPlayer().getUniqueId());
        if (s == null) return;
        Player p = e.getPlayer();
        boolean first = p.getUniqueId().equals(s.a);
        Location pre = first ? s.preA : s.preB;
        if (pre != null) e.setRespawnLocation(pre);
        // inventory restore happens now; respawn resets it empty for the dead player
        if (s.mode == Mode.OWN_KEEP) {
            applySnapshot(p, first ? s.snapA : s.snapB, first ? s.effectsA : s.effectsB);
        } else {
            clearInventory(p);
        }
        resetVitals(p);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        Session s = byPlayer.get(e.getPlayer().getUniqueId());
        if (s == null || s.ended) return;
        UUID winner = e.getPlayer().getUniqueId().equals(s.a) ? s.b : s.a;
        endDuel(s, winner, "quit");
    }

    @EventHandler
    public void onEntityRemove(EntityRemoveEvent e) {
        if (e.isRemovedByReplaced()) return;
        crystalCleanup(e.getEntity().getUniqueId());
    }

    private void crystalCleanup(UUID entityId) {
        // owners map cleanup happens lazily; crystal entities are short-lived. No-op hook for future tracking.
    }

    public void surrender(Player p) {
        Session s = byPlayer.get(p.getUniqueId());
        if (s == null) {
            Messages.send(p, "<" + Messages.RED + ">You are not in a duel.</" + Messages.RED + ">");
            return;
        }
        UUID winner = p.getUniqueId().equals(s.a) ? s.b : s.a;
        endDuel(s, winner, "surrender");
    }

    private void endDuel(Session s, UUID winnerId, String cause) {
        if (s.ended) return;
        s.ended = true;
        if (s.countdownTask != null) s.countdownTask.cancel();
        UUID loserId = winnerId.equals(s.a) ? s.b : s.a;
        boolean winnerFirst = winnerId.equals(s.a);
        long durationSecs = Math.max(0, (System.currentTimeMillis() - s.startedAtMs) / 1000);
        // arena rollback while chunks are hot, then free the slot
        restoreArena(s);
        freeSlot(s.slot);
        // remove dropped items inside the arena
        World world = arenaWorld();
        if (world != null) {
            int cx = (int) (SLOT_X + s.slot * SLOT_SPACING);
            world.getNearbyEntities(new Location(world, cx, FLOOR_Y + 1, 0), 16, 10, 16,
                e -> e instanceof org.bukkit.entity.Item).forEach(Entity::remove);
        }
        byPlayer.remove(s.a);
        byPlayer.remove(s.b);
        // money / elo / history (async)
        plugin.async(() -> {
            if (s.wager > 0) plugin.economy().credit(winnerId, s.wager * 2, "duel_wager_win", s.mode.name());
            int delta = plugin.economy().applyDuelElo(winnerId, loserId);
            if (plugin.cfg().duelWinShardBonus > 0) plugin.economy().creditShards(winnerId, plugin.cfg().duelWinShardBonus, "duel_win", s.mode.name());
            try {
                plugin.db().tx(c -> {
                    try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO duel_history (player_a, player_b, winner, mode, wager, risk_loot, duration_seconds, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                        ps.setString(1, s.a.toString());
                        ps.setString(2, s.b.toString());
                        ps.setString(3, winnerId.toString());
                        ps.setString(4, s.mode.name());
                        ps.setLong(5, s.wager);
                        ps.setBoolean(6, s.mode.riskLoot);
                        ps.setLong(7, durationSecs);
                        ps.setLong(8, System.currentTimeMillis());
                        ps.executeUpdate();
                    }
                    if (s.dbId > 0) {
                        try (PreparedStatement ps = c.prepareStatement("DELETE FROM active_duels WHERE id = ?")) {
                            ps.setLong(1, s.dbId);
                            ps.executeUpdate();
                        }
                    }
                    return null;
                });
            } catch (SQLException e) {
                plugin.getLogger().warning("duel history failed: " + e.getMessage());
            }
            plugin.redis().publish("duel_end", winnerId + " beat " + loserId + " elo+" + delta + " " + cause);
            // stash delta for messages via account cache refresh (elo already updated)
        });
        Player winner = Bukkit.getPlayer(winnerId);
        Player loser = Bukkit.getPlayer(loserId);
        boolean loserFirst = loserId.equals(s.a);
        String loserSnap = loserFirst ? s.snapA : s.snapB;
        String loserEffects = loserFirst ? s.effectsA : s.effectsB;
        String winnerSnap = winnerFirst ? s.snapA : s.snapB;
        String winnerEffects = winnerFirst ? s.effectsA : s.effectsB;
        // winner restore (immediate when online)
        if (winner != null && winner.isOnline()) {
            restoreFighter(winner, s, winnerSnap, winnerEffects, true, loserSnap);
        }
        // loser restore
        if (loser != null && loser.isOnline()) {
            if ("death".equals(cause)) {
                pendingRespawnRestore.put(loserId, s);
            } else {
                restoreFighter(loser, s, loserSnap, loserEffects, false, null);
                Location pre = loserFirst ? s.preA : s.preB;
                if (pre != null) loser.teleport(pre);
            }
        } else if (loser == null || !loser.isOnline()) {
            // offline loser (quit): own-keep items go to the vault for recovery
            if (s.mode == Mode.OWN_KEEP) {
                vaultSnapshot(loserId, loserSnap, "duel_quit_recovery");
            }
            // risk-loot loser items were already handed to the winner above
        }
        // result messages
        String winnerName = plugin.economy().uuidName(winnerId);
        String loserName = plugin.economy().uuidName(loserId);
        String result = "<" + Messages.PINK + "><bold>DUEL RESULT</bold></" + Messages.PINK + "> <white>" + winnerName + "</white> <gray>beat</gray> <white>" + loserName + "</white> <gray>(" + s.mode.label + ", " + cause + ")</gray>"
            + (s.wager > 0 ? " <gray>· pot</gray> <" + Messages.GREEN + ">" + Messages.money(s.wager * 2) + "</" + Messages.GREEN + ">" : "");
        if (winner != null && winner.isOnline()) {
            Messages.send(winner, result);
            winner.playSound(winner.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.1f);
        }
        if (loser != null && loser.isOnline() && !"death".equals(cause)) Messages.send(loser, result);
    }

    private void restoreFighter(Player p, Session s, String ownSnap, String ownEffects, boolean won, String loserSnapIfRisk) {
        switch (s.mode) {
            case OWN_KEEP -> applySnapshot(p, ownSnap, ownEffects);
            case OWN_RISK -> {
                applySnapshot(p, ownSnap, ownEffects);
                if (won && loserSnapIfRisk != null) {
                    for (ItemStack stack : decode41(loserSnapIfRisk)) {
                        if (stack != null && stack.getType() != Material.AIR) ClaimService.giveOrVault(plugin, p, stack);
                    }
                }
            }
            default -> clearInventory(p); // kit modes: nothing comes back
        }
        resetVitals(p);
        Location pre = p.getUniqueId().equals(s.a) ? s.preA : s.preB;
        if (won && pre != null) p.teleport(pre);
    }

    private void vaultSnapshot(UUID owner, String snapRaw, String source) {
        for (ItemStack stack : decode41(snapRaw)) {
            if (stack != null && stack.getType() != Material.AIR) plugin.claims().addAsync(owner, source, stack);
        }
    }

    /** Crash recovery: duels that were active at shutdown return their snapshots to the Claim Vault. */
    public void recoverActive() {
        plugin.async(() -> {
            try {
                List<String[]> rows = plugin.db().tx(c -> {
                    List<String[]> out = new ArrayList<>();
                    try (PreparedStatement ps = c.prepareStatement("SELECT id, player_a, player_b, snapshot_a, snapshot_b FROM active_duels")) {
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) out.add(new String[]{String.valueOf(rs.getLong("id")), rs.getString("player_a"), rs.getString("player_b"), rs.getString("snapshot_a"), rs.getString("snapshot_b")});
                        }
                    }
                    return out;
                });
                for (String[] row : rows) {
                    vaultSnapshot(UUID.fromString(row[1]), row[3], "duel_crash_recovery");
                    vaultSnapshot(UUID.fromString(row[2]), row[4], "duel_crash_recovery");
                    plugin.db().tx(c -> {
                        try (PreparedStatement ps = c.prepareStatement("DELETE FROM active_duels WHERE id = ?")) {
                            ps.setLong(1, Long.parseLong(row[0]));
                            ps.executeUpdate();
                        }
                        return null;
                    });
                }
                if (!rows.isEmpty()) plugin.getLogger().warning("Recovered " + rows.size() + " interrupted duel(s) into claim vaults");
            } catch (SQLException e) {
                plugin.getLogger().warning("Duel recovery failed: " + e.getMessage());
            }
        });
    }

    public void startTasks() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long now = System.currentTimeMillis();
            Iterator<Map.Entry<UUID, DuelRequest>> it = ((Map<UUID, DuelRequest>) requestsByTarget).entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, DuelRequest> entry = it.next();
                if (entry.getValue().expiresAt() < now) {
                    DuelRequest req = entry.getValue();
                    it.remove();
                    if (req.wagerCents() > 0) {
                        plugin.async(() -> plugin.economy().credit(req.challenger(), req.wagerCents(), "duel_wager_refund", null));
                        Player challenger = Bukkit.getPlayer(req.challenger());
                        if (challenger != null && challenger.isOnline()) {
                            Messages.actionBar(challenger, "<gray>Your duel challenge expired — wager refunded.</gray>");
                        }
                    }
                }
            }
        }, 200L, 200L);
    }

    @SuppressWarnings("unused")
    private static ItemStack unusedItem() { return null; }

    @SuppressWarnings("unused")
    private static Component unusedComp() { return null; }
}
