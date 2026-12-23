package dev.arena.homebase.bots;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.core.Ui;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.entity.LookAnchor;
import net.kyori.adventure.key.Key;
import java.util.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import dev.arena.homebase.common.PlayStyle;
import dev.arena.homebase.common.Grid;
import org.bukkit.World;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.*;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * Bot AI. All bots tick inside one task with a hard time budget (round-robin), so a big army degrades to slower
 * reactions instead of lagging the server. Bots far from any player think 10x less often.
 */
public final class BotService implements Listener {
    private final HomebasePlugin hb;
    private final NamespacedKey key;
    private final Map<UUID, Bot> bots = new LinkedHashMap<>();
    private final List<Bot> order = new ArrayList<>();
    private int cursor, counter;
    private BukkitTask task;
    private boolean listening;
    private double lastTickMs, totalMs;
    private long ticks;
    /** Bots bucketed by world and team, rebuilt every 10 ticks, so target searches only look at nearby enemies. */
    private final Map<World, Map<String, Grid<Bot>>> grids = new HashMap<>();
    private int gridAge = -100;
    public int maxBots = 500, budgetMs = 6;
    /** Pending scheduled army spawns not yet added to bots, so concurrent raise()/war() never overshoot maxBots. */
    public int pendingSpawns;
    /** Scripted SMP defaults: vanilla player-style names with no colored tags or subtitles. */
    public boolean vanillaLook = true;
    /** Holds all bots in place for scripted scenes/dialogue. */
    public boolean frozen;
    /** Null actively aggro any non-exempt survival player who enters range (even if set to stay/guard). */
    public boolean nullAggroClose = true;
    /** Temporarily makes Null passive for scripted cutscenes. */
    public boolean nullPassive;
    public double nullAggroRadius = 32.0;
    /** Whether clown soldiers place cobwebs and lava during combat (default false: normal melee combat). */
    public boolean clownUtilities = false;
    /** Set by Kits › Bot kits: dresses new bots in a kit instead of the default gear. */
    public java.util.function.BiConsumer<Bot.Arch, EntityEquipment> dresser;

    public BotService(HomebasePlugin hb) { this.hb = hb; this.key = new NamespacedKey(hb, "bot"); }

    public int count() { return bots.size(); }
    public double lastTickMs() { return lastTickMs; }
    /** Average AI time per tick since the last reset (used by the self-test benchmark). */
    public double averageTickMs() { return ticks == 0 ? 0 : totalMs / ticks; }
    public void resetStats() { ticks = 0; totalMs = 0; }
    public boolean isBot(Entity e) { return e != null && bots.containsKey(e.getUniqueId()); }
    public Bot get(Entity e) { return e == null ? null : bots.get(e.getUniqueId()); }
    public Collection<Bot> all() { return Collections.unmodifiableCollection(bots.values()); }

    private static ItemStack item(Material m, Object... enchants) {
        ItemStack i = new ItemStack(m);
        for (int n = 0; n + 1 < enchants.length; n += 2) i.addUnsafeEnchantment((Enchantment) enchants[n], (Integer) enchants[n + 1]);
        return i;
    }
    private static Material spear(Bot.Tier t) {
        Material m = Material.matchMaterial(t == Bot.Tier.HARD ? "NETHERITE_SPEAR" : t == Bot.Tier.NORMAL ? "DIAMOND_SPEAR" : "IRON_SPEAR");
        return m == null ? Material.TRIDENT : m;
    }

    private void applyNameLook(Mannequin b, String name, Bot.Arch arch, Bot.Tier tier, String team) {
        if (vanillaLook) {
            b.customName(Component.text(name));
            b.setCustomNameVisible(true);
            b.setDescription(null);
        } else {
            b.customName(Component.text(name, arch == Bot.Arch.NULL ? Ui.mode("unstable") : tier == Bot.Tier.HARD ? Ui.BAD : tier == Bot.Tier.NORMAL ? Ui.WARN : Ui.ON));
            b.setCustomNameVisible(true);
            b.setDescription(Component.text(arch.name().toLowerCase(Locale.ROOT) + " · " + tier.name().toLowerCase(Locale.ROOT) + (team != null ? " · " + team : ""), Ui.GREY));
        }
    }

    /** Updates every living bot's nameplate and subtitle immediately after toggling Vanilla Look. */
    public void refreshVanillaLook() {
        for (Bot b : bots.values()) {
            if (!b.body.isValid()) continue;
            Component existing = b.body.customName();
            String plain = existing == null
                ? (b.arch == Bot.Arch.NULL ? Names.nullName() : Names.normalName())
                : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(existing);
            applyNameLook(b.body, plain, b.arch, b.tier, b.team);
        }
    }

    public Bot spawn(Location at, Bot.Arch arch, Bot.Tier tier, String team, UUID owner, String name) {
        if (bots.size() >= maxBots) throw new IllegalStateException("Bot limit reached (" + maxBots + "). Raise it in Combat › Practice bots.");
        listen();
        Mannequin m = dev.arena.homebase.core.Platform.spawn(at, Mannequin.class, b -> {
            b.setPersistent(false);
            applyNameLook(b, name, arch, tier, team);
            b.getPersistentDataContainer().set(key, PersistentDataType.STRING, arch.name());
            equip(b.getEquipment(), arch, tier);
            Names.NullRank nullRank = arch == Bot.Arch.NULL ? Names.nullRank(name) : Names.NullRank.SOLDIER;
            if (arch == Bot.Arch.NULL) {
                nullKit(b.getEquipment(), nullRank);
            } else if (dresser != null) {
                try { dresser.accept(arch, b.getEquipment()); } catch (Exception ex) { hb.getLogger().warning("Bot kit failed: " + ex); }
            }
            if (arch == Bot.Arch.NULL && nullRank == Names.NullRank.SOLDIER && dresser != null) {
                try { dresser.accept(arch, b.getEquipment()); } catch (Exception ex) { hb.getLogger().warning("Bot kit failed: " + ex); }
            }
            double hp = arch == Bot.Arch.NULL
                ? switch (nullRank) { case COMMANDER -> 80; case GENERAL -> 70; case SOLDIER -> 60; }
                : switch (arch) { case SLAYER -> 60; case STACKED, CLOWN -> 24; case TRADER -> 40; default -> 20; };
            var attr = b.getAttribute(Attribute.MAX_HEALTH);
            if (attr != null) attr.setBaseValue(hp);
            b.setHealth(hp);
            if (arch == Bot.Arch.SLAYER) b.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, PotionEffect.INFINITE_DURATION, 0, false, false));
            if (arch == Bot.Arch.NULL) blackSkin(b);
            // Clowns fight in their own lava.
            if (arch == Bot.Arch.CLOWN) b.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, PotionEffect.INFINITE_DURATION, 0, false, false));
            if (arch == Bot.Arch.TRADER) b.setImmovable(true);
        });
        if (arch == Bot.Arch.NULL) {
            // Re-sync skin patch once the entity is tracked in the world so nearby clients always receive the black skin.
            Bukkit.getScheduler().runTaskLater(hb, () -> {
                if (m.isValid()) applyBlackSkinNow(m);
            }, 1L);
        }
        Bot bot = new Bot(m, arch, tier, team, owner);
        // Spread target searches over different ticks, so an army spawned together doesn't think in one spike.
        bot.age = ThreadLocalRandom.current().nextInt(10);
        bots.put(m.getUniqueId(), bot);
        order.add(bot);
        return bot;
    }

    /** Default gear for an archetype and tier (also used for VexBot bots, which are real players). */
    public void equip(EntityEquipment eq, Bot.Arch arch, Bot.Tier t) {
        boolean neth = t == Bot.Tier.HARD || arch == Bot.Arch.STACKED || arch == Bot.Arch.CLOWN;
        int prot = t == Bot.Tier.HARD ? 4 : t == Bot.Tier.NORMAL ? 2 : 0;
        Material helm = neth ? Material.NETHERITE_HELMET : Material.DIAMOND_HELMET, chest = neth ? Material.NETHERITE_CHESTPLATE : Material.DIAMOND_CHESTPLATE,
            legs = neth ? Material.NETHERITE_LEGGINGS : Material.DIAMOND_LEGGINGS, boots = neth ? Material.NETHERITE_BOOTS : Material.DIAMOND_BOOTS;
        if (t == Bot.Tier.EASY && arch != Bot.Arch.STACKED && arch != Bot.Arch.CLOWN) { helm = Material.IRON_HELMET; chest = Material.IRON_CHESTPLATE; legs = Material.IRON_LEGGINGS; boots = Material.IRON_BOOTS; }
        if (arch == Bot.Arch.TRADER) { eq.setHelmet(item(Material.LEATHER_HELMET)); eq.setItemInMainHand(item(Material.EMERALD)); return; }
        eq.setHelmet(prot > 0 ? item(helm, Enchantment.PROTECTION, prot) : item(helm));
        eq.setChestplate(prot > 0 ? item(chest, Enchantment.PROTECTION, prot) : item(chest));
        eq.setLeggings(prot > 0 ? item(legs, Enchantment.PROTECTION, prot) : item(legs));
        eq.setBoots(prot > 0 ? item(boots, Enchantment.PROTECTION, prot) : item(boots));
        Material sword = neth ? Material.NETHERITE_SWORD : t == Bot.Tier.EASY ? Material.IRON_SWORD : Material.DIAMOND_SWORD;
        switch (arch) {
            case ARCHER -> eq.setItemInMainHand(item(Material.BOW, Enchantment.POWER, t == Bot.Tier.HARD ? 4 : 2));
            case MACE -> eq.setItemInMainHand(item(Material.MACE));
            case SPEAR -> eq.setItemInMainHand(item(spear(t)));
            default -> eq.setItemInMainHand(item(sword, Enchantment.SHARPNESS, t == Bot.Tier.HARD ? 5 : 2));
        }
        if (arch == Bot.Arch.CLOWN) trim(eq, TrimMaterial.REDSTONE);
        if (arch == Bot.Arch.NULL) nullKit(eq);
        if (t != Bot.Tier.EASY && (arch == Bot.Arch.MACE || arch == Bot.Arch.SPEAR || arch == Bot.Arch.STACKED || arch == Bot.Arch.CLOWN)) eq.setItemInOffHand(item(Material.SHIELD));
        else if (arch == Bot.Arch.STACKED) eq.setItemInOffHand(item(Material.TOTEM_OF_UNDYING));
    }

    /** Solid black all over, using a texture every vanilla client already has (no resource pack). */
    private void blackSkin(Mannequin m) {
        m.addScoreboardTag("homebase_black_skin");
        // Cardboard drops the skin part of a profile; the Cardboard fixes mod sees the tag and writes it.
        if (dev.arena.homebase.core.Platform.CARDBOARD) return;
        m.setProfile(ResolvableProfile.resolvableProfile().skinPatch(p -> p.body(Key.key("minecraft", "block/black_concrete"))).build());
    }

    /** Re-applies the black skin once tracked in the world so clients always receive the profile texture metadata. */
    private void applyBlackSkinNow(Mannequin m) {
        try {
            if (!dev.arena.homebase.core.Platform.CARDBOARD) {
                m.setProfile(ResolvableProfile.resolvableProfile().skinPatch(p -> p.body(Key.key("minecraft", "block/black_concrete"))).build());
            }
            Bukkit.dispatchCommand(Bukkit.createCommandSender(feedback -> {}),
                "data merge entity " + m.getUniqueId() + " {profile:{texture:\"minecraft:block/black_concrete\"}}");
        } catch (Exception ignored) {
            // Keep the API profile patch applied above even if data command is restricted.
        }
    }

    /** The clown army's leader wears the bundled "clown" kit. */
    public void dressLeader(EntityEquipment eq) {
        dev.arena.homebase.kits.KitLibrary.Kit k = hb.kits.bundled("clown");
        if (k != null) hb.kits.wear(eq, k);
    }

    // ---------------- clown utilities: cobwebs and lava ----------------

    private record Placed(Block block, Material type, int until) {}
    private final List<Placed> placed = new ArrayList<>();

    /** A cobweb, then lava, at the feet of a clown's target. Both disappear again after a few seconds. */
    private void utility(Bot b, LivingEntity t, double dist) {
        if (b.utilityCd > 0 || dist > 6 || !b.body.hasLineOfSight(t)) return;
        Block feet = t.getLocation().getBlock();
        boolean lava = b.utilities % 2 == 1;
        Material type = lava ? Material.LAVA : Material.COBWEB;
        // Lava goes into the clown's own cobweb: stuck first, then burned.
        boolean web = lava && placed.removeIf(p -> p.block.equals(feet) && p.type == Material.COBWEB && feet.getType() == Material.COBWEB);
        if (!web && !(feet.getType().isAir() || feet.isReplaceable() && !feet.isLiquid())) return;
        // No block update, so the lava stays one block and doesn't flow.
        feet.setType(type, false);
        // Lava is gone before its first flow tick.
        placed.add(new Placed(feet, type, counter + (lava ? 28 : 120)));
        b.utilities++;
        b.utilityCd = lava ? 100 : 60;
        b.body.swingMainHand();
    }

    private void expireUtilities(boolean all) {
        placed.removeIf(p -> {
            if (!all && counter < p.until) return false;
            Material now = p.block.getType();
            // Water may have turned the lava to obsidian in the meantime.
            if (now == p.type || p.type == Material.LAVA && now == Material.OBSIDIAN) p.block.setType(Material.AIR, true);
            return true;
        });
    }

    public int utilityBlocks() { return placed.size(); }

    /** The Null always wear the server owner's Null kit (the bundled "nullsolider"): armour, sword and shield. */
    private void nullKit(EntityEquipment eq) {
        nullKit(eq, Names.NullRank.SOLDIER);
    }

    private void nullKit(EntityEquipment eq, Names.NullRank rank) {
        dev.arena.homebase.kits.KitLibrary.Kit k = hb.kits.nullKit(rank);
        if (k != null) hb.kits.wear(eq, k);
    }

    // ---------------- who the clown army leaves alone ----------------

    private record Spared(boolean value, int until) {}
    private final Map<UUID, Spared> spared = new HashMap<>();
    private final Map<UUID, Spared> totemHolders = new HashMap<>();
    private final Map<UUID, Integer> leaderHealCd = new HashMap<>();
    private final Map<UUID, Integer> leaderTurtleCd = new HashMap<>();
    private final Map<UUID, Integer> leaderHurtAt = new HashMap<>();
    /** Last supportive potion type thrown by a Null (used by the self-test). */
    public volatile PotionType lastNullPotion;
    public volatile int nullPotionsThrown;

    /** True when e is a player carrying a Totem of Null anywhere in their inventory. Cached briefly. */
    public boolean hasNullTotem(LivingEntity e) {
        if (!(e instanceof Player p)) return false;
        Spared s = totemHolders.get(p.getUniqueId());
        if (s != null && s.until > counter) return s.value;
        boolean has = false;
        for (ItemStack it : p.getInventory().getContents()) {
            if (dev.arena.homebase.modes.UnstableMode.isTotem(it)) { has = true; break; }
        }
        if (totemHolders.size() > 512) totemHolders.clear();
        totemHolders.put(p.getUniqueId(), new Spared(has, counter + 10));
        return has;
    }

    /** Clears the Totem of Null cache so tests and immediate checks see inventory changes right away. */
    public void clearNullCache() { totemHolders.clear(); }

    /** Invisible, or wearing the clown trims on all four armour pieces. Remembered for half a second. */
    public boolean spared(LivingEntity e) {
        Spared s = spared.get(e.getUniqueId());
        if (s != null && s.until > counter) return s.value;
        int pieces = 0;
        EntityEquipment eq = e.getEquipment();
        if (eq != null) for (ItemStack i : eq.getArmorContents())
            if (i != null && i.getItemMeta() instanceof ArmorMeta m && m.getTrim() != null && dev.arena.homebase.common.ClownRule.piece(
                m.getTrim().getMaterial() == TrimMaterial.REDSTONE, m.getTrim().getPattern() == TrimPattern.FLOW, m.getTrim().getPattern() == TrimPattern.SILENCE)) pieces++;
        boolean value = dev.arena.homebase.common.ClownRule.spares(e.isInvisible() || e.hasPotionEffect(PotionEffectType.INVISIBILITY), pieces);
        if (spared.size() > 2048) spared.clear();
        spared.put(e.getUniqueId(), new Spared(value, counter + 10));
        return value;
    }

    /** May this bot start a fight with e on its own? */
    private boolean picks(Bot b, LivingEntity e) { return enemy(b, e) && (b.arch != Bot.Arch.CLOWN || !spared(e)); }

    /** The target a bot would choose right now (used by the self-test). */
    public LivingEntity scan(Bot b) {
        spared.clear();
        rebuildGrids();
        return findTarget(b);
    }

    /** Nether Kingdom look: Silence-trimmed netherite, redstone for soldiers and gold for commanders. */
    public static void trim(EntityEquipment eq, TrimMaterial material) {
        ItemStack[] armour = eq.getArmorContents();
        for (ItemStack i : armour)
            if (i != null && i.getItemMeta() instanceof ArmorMeta m) { m.setTrim(new ArmorTrim(material, TrimPattern.SILENCE)); i.setItemMeta(m); }
        eq.setArmorContents(armour);
    }

    private void listen() {
        if (listening) return;
        Bukkit.getPluginManager().registerEvents(this, hb);
        task = Bukkit.getScheduler().runTaskTimer(hb, this::tick, 1L, 1L);
        listening = true;
    }

    public void remove(Bot b) {
        bots.remove(b.body.getUniqueId());
        order.remove(b);
        if (b.body.isValid()) b.body.remove();
    }

    /** Goes up on every "remove all", so soldiers still queued to spawn are cancelled. */
    private int generation;
    public int generation() { return generation; }

    public int removeAll() {
        generation++;
        pendingSpawns = 0;
        int n = bots.size();
        for (Bot b : new ArrayList<>(bots.values())) remove(b);
        expireUtilities(true);
        return n;
    }

    // ---------------- tick ----------------

    private void tick() {
        long start = System.nanoTime(), budget = budgetMs * 1_000_000L;
        counter++;
        playerSpots.clear();
        if (!placed.isEmpty()) expireUtilities(false);
        if (frozen) {
            lastTickMs = (System.nanoTime() - start) / 1e6;
            totalMs += lastTickMs;
            ticks++;
            return;
        }
        int n = order.size();
        for (int done = 0; done < n && !order.isEmpty(); done++) {
            if (System.nanoTime() - start > budget) break;
            if (cursor >= order.size()) cursor = 0;
            Bot b = order.get(cursor++);
            if (!b.body.isValid() || b.body.isDead() || (b.expiresAt > 0 && System.currentTimeMillis() > b.expiresAt)) {
                int removedAt = cursor - 1;
                remove(b);
                cursor = Math.max(0, removedAt);
                continue;
            }
            try { think(b); } catch (Exception e) { hb.getLogger().warning("Bot AI error: " + e); int removedAt = cursor - 1; remove(b); cursor = Math.max(0, removedAt); }
        }
        lastTickMs = (System.nanoTime() - start) / 1e6;
        totalMs += lastTickMs;
        ticks++;
    }

    /** Player positions, read once per tick instead of once per idle bot. */
    private final Map<World, List<double[]>> playerSpots = new HashMap<>();
    private final Location scratch = new Location(null, 0, 0, 0);

    private boolean nearPlayer(Bot b) {
        List<double[]> players = playerSpots.computeIfAbsent(b.body.getWorld(), w -> {
            List<double[]> l = new ArrayList<>();
            for (Player p : w.getPlayers()) { p.getLocation(scratch); l.add(new double[]{scratch.getX(), scratch.getY(), scratch.getZ()}); }
            return l;
        });
        if (players.isEmpty()) return false;
        b.body.getLocation(scratch);
        for (double[] p : players) {
            double x = p[0] - scratch.getX(), y = p[1] - scratch.getY(), z = p[2] - scratch.getZ();
            if (x * x + y * y + z * z < 64 * 64) return true;
        }
        return false;
    }

    private boolean enemy(Bot b, LivingEntity e) {
        if (e == null || !e.isValid() || e.isDead() || e.equals(b.body) || !e.getWorld().equals(b.body.getWorld())) return false;
        if (b.arch == Bot.Arch.NULL && nullPassive) return false;
        if (e instanceof Player p) {
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return false;
            // Clowns and Null attack everyone, even the player who summoned them!
            if (b.arch != Bot.Arch.CLOWN && b.arch != Bot.Arch.NULL && p.getUniqueId().equals(b.owner)) return false;
            if (b.arch == Bot.Arch.NULL && hasNullTotem(p)) return false;
            return true;
        }
        Bot o = get(e);
        if (o != null) {
            if (o.arch == Bot.Arch.TRADER || o.dummy) return false;
            // Null never fight other Null, and go after every other bot.
            if (b.arch == Bot.Arch.NULL) return o.arch != Bot.Arch.NULL;
            // Sent after it, or it attacked the owner: team or no team.
            if (b.owner != null && !b.owner.equals(o.owner) && e.getUniqueId().equals(b.provoker)) return true;
            // Opposing teams always fight (including Clown vs Clown wars on different teams).
            if (b.team != null && o.team != null && !b.team.equals(o.team)) return true;
            // Un-teamed clowns go for everyone who isn't a clown.
            if (b.arch == Bot.Arch.CLOWN && o.arch != Bot.Arch.CLOWN) return b.team == null || !b.team.equals(o.team);
            return false;
        }
        // A bot with an owner also fights the mob that attacked them, or that it was sent after.
        return b.owner != null && e instanceof Mob && e.getUniqueId().equals(b.provoker);
    }

    /** Only players and other bots can be targets, so check those directly instead of searching every nearby entity. */
    private LivingEntity findTarget(Bot b) {
        LivingEntity best = null;
        double range = b.arch == Bot.Arch.NULL ? Math.max(8.0, nullAggroRadius) : 32.0;
        double bestD = range * range;
        Location here = b.body.getLocation();
        for (Player p : b.body.getWorld().getPlayers()) {
            double d = p.getLocation().distanceSquared(here);
            if (d < bestD && picks(b, p)) { bestD = d; best = p; }
        }
        if (b.team == null && b.arch != Bot.Arch.CLOWN && b.arch != Bot.Arch.NULL) return best;
        if (counter - gridAge >= 10) rebuildGrids();
        Map<String, Grid<Bot>> teams = grids.get(here.getWorld());
        if (teams == null) return best;
        for (Map.Entry<String, Grid<Bot>> team : teams.entrySet()) {
            if (b.team != null && team.getKey().equals(b.team)) continue;
            Bot o = team.getValue().nearest(here.getX(), here.getY(), here.getZ(), Math.sqrt(bestD), x -> x != b && picks(b, x.body));
            if (o == null) continue;
            double d = o.body.getLocation().distanceSquared(here);
            if (d < bestD) { bestD = d; best = o.body; }
        }
        return best;
    }

    private void rebuildGrids() {
        gridAge = counter;
        grids.clear();
        for (Bot o : order) {
            if (!o.body.isValid()) continue;
            Location l = o.body.getLocation();
            grids.computeIfAbsent(l.getWorld(), w -> new HashMap<>()).computeIfAbsent(o.team == null ? "" : o.team, t -> new Grid<>()).add(l.getX(), l.getY(), l.getZ(), o);
        }
    }

    private void think(Bot b) {
        b.age++;
        if (b.attackCd > 0) b.attackCd--;
        if (b.abilityCd > 0) b.abilityCd--;
        if (b.blockTicks > 0 && --b.blockTicks == 0) b.body.clearActiveItem();
        if (b.shieldOff > 0) b.shieldOff--;
        if (b.gappleCd > 0) b.gappleCd--;
        if (b.utilityCd > 0) b.utilityCd--;
        if (b.potionCd > 0) b.potionCd--;
        if (b.wanderTicks > 0) b.wanderTicks--;
        if (b.sneakTicks > 0 && --b.sneakTicks == 0) b.body.setSneaking(false);
        if (b.critWindow > 0) b.critWindow--;
        Mannequin m = b.body;
        if (b.dummy) return;
        if (b.arch == Bot.Arch.TRADER) {
            if (b.age % 20 == 0) { Player p = nearestPlayer(m, 8); if (p != null) m.lookAt(p.getEyeLocation().getX(), p.getEyeLocation().getY(), p.getEyeLocation().getZ(), LookAnchor.EYES); }
            return;
        }
        if (b.mimic != null && (b.mimic.liveMirror || (b.mimic.learning && b.target == null))) return;
        if (b.mimic != null && !b.mimic.frames.isEmpty() && b.target == null) return;
        if (b.mimic != null && b.mimic.learning) { spar(b); return; }
        boolean active = b.target != null || b.walkTo != null || b.follow;
        // Idle bots far from players only wake to look for a target (the same beat as the search below).
        if (!active && b.age % 10 != 0 && !nearPlayer(b)) return;
        Player leader = b.owner == null ? null : Bukkit.getPlayer(b.owner);
        if (b.arch == Bot.Arch.NULL && leader != null && leader.isOnline() && !leader.isDead() && hasNullTotem(leader)) supportLeader(b, leader);
        boolean nullScanNow = b.arch == Bot.Arch.NULL && nullAggroClose && !nullPassive && b.age % 2 == 0;
        if ((b.age % 10 == 0 || nullScanNow) && !enemy(b, b.target)) {
            if (b.arch == Bot.Arch.NULL && nullPassive) b.target = null;
            else if (b.arch == Bot.Arch.NULL && nullAggroClose) b.target = findTarget(b);
            else if (b.arch == Bot.Arch.CLOWN) b.target = findTarget(b);
            else b.target = b.guard && b.arch != Bot.Arch.NULL ? null : b.stay && b.target == null ? findTargetWithin(b, 8) : findTarget(b);
        }
        // A clown drops a target that turns invisible or puts the trims on, unless that target attacked first.
        if (b.arch == Bot.Arch.CLOWN && b.target != null && !b.target.getUniqueId().equals(b.provoker) && spared(b.target)) b.target = null;
        // Null immediately spare anyone who picks up a Totem of Null, or everyone if passive cutscene mode is on.
        if (b.arch == Bot.Arch.NULL && b.target != null && (nullPassive || hasNullTotem(b.target))) b.target = null;
        if (b.target != null && (!enemy(b, b.target) || b.target.getLocation().distanceSquared(m.getLocation()) > 48 * 48)) b.target = null;

        if (b.walkTo != null && b.target == null) {
            Vector to = b.walkTo.toVector().subtract(m.getLocation().toVector());
            if (!b.walkTo.getWorld().equals(m.getWorld()) || horizontal(to) < 1.2) { b.walkTo = null; return; }
            face(m, b.walkTo.clone().add(0, 1.6, 0));
            move(b, to, b.tier.speed * 0.8);
            return;
        }
        if (b.target == null) {
            if (b.arch == Bot.Arch.NULL) {
                boolean far = leader == null || !leader.isOnline() || !leader.getWorld().equals(m.getWorld())
                    || leader.getLocation().distanceSquared(m.getLocation()) > 100 * 100;
                if (far) { wander(b); return; }
                if (b.follow) {
                    Vector to = leader.getLocation().toVector().subtract(m.getLocation().toVector());
                    double h = horizontal(to);
                    if (h > 45) {
                        Location dest = leader.getLocation().add(to.clone().setY(0).normalize().multiply(-7.0));
                        dest.setY(BotMods.standY(dest, leader.getLocation().getY()));
                        m.teleport(dest);
                    }
                    else if (b.slot != null) {
                        Vector spot = formationSpot(leader, b.slot).toVector().subtract(m.getLocation().toVector());
                        if (horizontal(spot) > 0.8) { face(m, leader.getEyeLocation()); move(b, spot, Math.min(b.tier.speed, 0.1 + horizontal(spot) * 0.1)); }
                        else { Location out = m.getLocation().add(leader.getLocation().getDirection().setY(0).multiply(6)); face(m, out.add(0, 1.6, 0)); }
                    }
                    else if (h > 7.5) { face(m, leader.getEyeLocation()); move(b, to, b.tier.speed); }
                    else if (h < 4.8 && h > 0.05) { face(m, leader.getEyeLocation()); move(b, to.clone().multiply(-1), b.tier.speed * 0.65); }
                }
                return;
            }
            Player owner = leader;
            if (b.follow && owner != null && owner.getWorld().equals(m.getWorld())) {
                Vector to = owner.getLocation().toVector().subtract(m.getLocation().toVector());
                if (horizontal(to) > 40) m.teleport(owner.getLocation());
                else if (b.slot != null) {
                    Vector spot = formationSpot(owner, b.slot).toVector().subtract(m.getLocation().toVector());
                    if (horizontal(spot) > 0.8) { face(m, owner.getEyeLocation()); move(b, spot, Math.min(b.tier.speed, 0.1 + horizontal(spot) * 0.1)); }
                    else { Location out = m.getLocation().add(owner.getLocation().getDirection().setY(0).multiply(5)); face(m, out.add(0, 1.6, 0)); }
                }
                else if (horizontal(to) > 3.5) { face(m, owner.getEyeLocation()); move(b, to, b.tier.speed); }
            }
            return;
        }
        LivingEntity t = b.target;
        face(m, t.getEyeLocation());
        Vector to = t.getLocation().toVector().subtract(m.getLocation().toVector());
        double dist = to.length();
        if (b.mimic != null) { mimic(b, t, to, dist); return; }
        if ((b.arch == Bot.Arch.STACKED || b.arch == Bot.Arch.CLOWN) && m.getHealth() < 8 && b.gappleCd <= 0) gapple(b);
        if (b.arch == Bot.Arch.CLOWN && clownUtilities) utility(b, t, dist);
        switch (b.arch) {
            case ARCHER -> archer(b, t, to, dist);
            case MACE -> mace(b, t, to, dist);
            case SPEAR -> spear(b, t, to, dist);
            case SLAYER, NULL -> slayer(b, t, to, dist);
            default -> melee(b, t, to, dist, 3.0);
        }
    }

    /** When a Null's leader is over 100 blocks away, they roam and do random stuff until someone approaches. */
    private void wander(Bot b) {
        Mannequin m = b.body;
        var rng = ThreadLocalRandom.current();
        if (b.wanderTicks <= 0 || b.wanderTo == null || !b.wanderTo.getWorld().equals(m.getWorld())) {
            double ang = rng.nextDouble(Math.PI * 2), r = rng.nextDouble(4, 14);
            Location here = m.getLocation();
            double tx = here.getX() + Math.cos(ang) * r, tz = here.getZ() + Math.sin(ang) * r;
            b.wanderTo = new Location(here.getWorld(), tx, BotMods.standY(new Location(here.getWorld(), tx, here.getY(), tz), here.getY()), tz);
            b.wanderTicks = rng.nextInt(60, 160);
            b.wanderYaw = (float) rng.nextDouble(360);
            if (rng.nextInt(4) == 0) { m.swingMainHand(); }
            if (rng.nextInt(5) == 0) { m.setSneaking(true); b.sneakTicks = rng.nextInt(12, 28); }
        }
        Vector to = b.wanderTo.toVector().subtract(m.getLocation().toVector());
        if (horizontal(to) > 1.4) {
            face(m, b.wanderTo.clone().add(0, 1.6, 0));
            move(b, to, b.tier.speed * 0.45);
            if (m.isOnGround() && rng.nextInt(45) == 0) m.setVelocity(m.getVelocity().setY(0.42));
        } else if (b.age % 25 == 0) {
            m.setRotation(b.wanderYaw + (float) rng.nextDouble(-40, 40), (float) rng.nextDouble(-15, 15));
        }
    }

    /** Null throw splash Instant Health II and Turtle Master potions to support their leader. */
    private void supportLeader(Bot b, Player leader) {
        if (b.potionCd > 0) return;
        Mannequin m = b.body;
        if (!leader.getWorld().equals(m.getWorld())) return;
        double d2 = leader.getLocation().distanceSquared(m.getLocation());
        if (d2 > 16 * 16) return;
        UUID id = leader.getUniqueId();
        var max = leader.getAttribute(Attribute.MAX_HEALTH);
        double maxHp = max == null ? 20.0 : max.getValue();
        int healReady = leaderHealCd.getOrDefault(id, 0);
        if (leader.getHealth() < maxHp * 0.75 && counter >= healReady) {
            throwPotion(b, leader, PotionType.STRONG_HEALING);
            leaderHealCd.put(id, counter + 100);
            b.potionCd = 160;
            return;
        }
        int hurtAt = leaderHurtAt.getOrDefault(id, -10000);
        boolean inFight = b.target != null || counter - hurtAt < 100;
        var res = leader.getPotionEffect(PotionEffectType.RESISTANCE);
        boolean hasTurtle = res != null && res.getAmplifier() >= 2;
        int turtleReady = leaderTurtleCd.getOrDefault(id, 0);
        if (inFight && !hasTurtle && counter >= turtleReady) {
            throwPotion(b, leader, PotionType.TURTLE_MASTER);
            leaderTurtleCd.put(id, counter + 400);
            b.potionCd = 160;
        }
    }

    public void throwPotion(Bot b, LivingEntity to, PotionType type) {
        Mannequin m = b.body;
        Location from = m.getEyeLocation();
        Vector d = to.getLocation().add(0, 0.5, 0).toVector().subtract(from.toVector());
        double len = d.length();
        Vector vel = len < 1.5 ? new Vector(0, 0.15, 0) : d.normalize().multiply(Math.min(0.9, 0.35 + len * 0.045)).setY(0.28);
        ItemStack pot = new ItemStack(Material.SPLASH_POTION);
        if (pot.getItemMeta() instanceof PotionMeta pm) { pm.setBasePotionType(type); pot.setItemMeta(pm); }
        m.swingMainHand();
                SplashPotion thrown = m.launchProjectile(SplashPotion.class, vel);
        thrown.setItem(pot);
        lastNullPotion = type;
        nullPotionsThrown++;
    }

    private LivingEntity findTargetWithin(Bot b, double r) {
        LivingEntity t = findTarget(b);
        return t != null && t.getLocation().distance(b.body.getLocation()) <= r ? t : null;
    }

    private static Player nearestPlayer(Entity e, double r) {
        Player best = null;
        double bd = r * r;
        for (Player p : e.getWorld().getPlayers()) { double d = p.getLocation().distanceSquared(e.getLocation()); if (d < bd) { bd = d; best = p; } }
        return best;
    }

    private static double horizontal(Vector v) { return Math.sqrt(v.getX() * v.getX() + v.getZ() * v.getZ()); }
    private static void face(Mannequin m, Location eye) { m.lookAt(eye.getX(), eye.getY(), eye.getZ(), LookAnchor.EYES); }

    /** Walk/sprint along dir (horizontal), auto-jumping 1-block steps; hard bots strafe when close. */
    private void move(Bot b, Vector dir, double speed) {
        Mannequin m = b.body;
        Vector d = dir.clone().setY(0);
        if (d.lengthSquared() < 1e-4) return;
        d.normalize();
        Vector v = m.getVelocity();
        v.setX(d.getX() * speed);
        v.setZ(d.getZ() * speed);
        if (m.isOnGround()) {
            Block ahead = m.getLocation().add(d.getX() * 0.9, 0.1, d.getZ() * 0.9).getBlock();
            if (ahead.getType().isSolid() && !ahead.getRelative(0, 1, 0).getType().isSolid() && !m.getLocation().getBlock().getRelative(0, 2, 0).getType().isSolid()) v.setY(0.42);
        }
        m.setVelocity(v);
    }

    private void strafe(Bot b, Vector to, double speed) {
        if (--b.strafeTimer <= 0) { b.strafeDir = -b.strafeDir; b.strafeTimer = 12 + ThreadLocalRandom.current().nextInt(20); }
        Vector side = new Vector(-to.getZ(), 0, to.getX());
        if (side.lengthSquared() < 1e-4) return;
        side.normalize().multiply(b.strafeDir);
        Vector fwd = to.clone().setY(0).normalize().multiply(0.35);
        move(b, side.add(fwd), speed * 0.85);
    }

    private double weapon(Bot b) {
        Material m = b.body.getEquipment().getItemInMainHand().getType();
        return switch (m) {
            case NETHERITE_SWORD -> 8 + 3; case DIAMOND_SWORD -> 7 + 1.5; case IRON_SWORD -> 6; case MACE -> 6; case BOW -> 2;
            default -> m.name().endsWith("_SPEAR") || m == Material.TRIDENT ? 6 : 4;
        };
    }

    private void hit(Bot b, LivingEntity t, double damage, boolean crit) {
        Mannequin m = b.body;
        m.swingMainHand();
        t.damage(damage * (crit ? 1.5 : 1.0) * b.tier.damage, m);
        if (crit) m.getWorld().spawnParticle(Particle.CRIT, t.getLocation().add(0, 1, 0), 12, 0.3, 0.4, 0.3, 0.1);
        if (b.arch == Bot.Arch.NULL) { t.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 40, 0)); t.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 20, 0)); }
        b.attackCd = b.tier.attackCd;
    }

    /** Sword fighting. Hard bots jump-crit and strafe. */
    private void melee(Bot b, LivingEntity t, Vector to, double dist, double reach) {
        Mannequin m = b.body;
        boolean hard = b.tier == Bot.Tier.HARD;
        if (dist > reach - 0.4) move(b, to, b.tier.speed);
        else if (hard) strafe(b, to, b.tier.speed);
        if (dist <= reach && b.attackCd <= 0 && m.hasLineOfSight(t)) {
            boolean falling = !m.isOnGround() && m.getVelocity().getY() < -0.05;
            boolean crit = falling || b.critWindow > 0;
            if (hard && !crit && m.isOnGround() && b.critWait < 10) {
                if (b.critWait == 0) { Vector v = m.getVelocity(); v.setY(0.42); m.setVelocity(v); }
                b.critWait++;
                return;
            }
            b.critWait = 0;
            hit(b, t, weapon(b), crit && b.tier != Bot.Tier.EASY);
        }
    }

    private void archer(Bot b, LivingEntity t, Vector to, double dist) {
        Mannequin m = b.body;
        if (b.tier == Bot.Tier.HARD && dist < 3) { melee(b, t, to, dist, 3.0); return; }
        if (dist < 7) move(b, to.clone().multiply(-1), b.tier.speed);
        else if (dist > 15) move(b, to, b.tier.speed);
        else if (b.tier != Bot.Tier.EASY) strafe(b, to, b.tier.speed * 0.7);
        if (b.abilityCd > 0 || !m.hasLineOfSight(t) || dist > 24) return;
        if (b.drawTicks == 0) { m.startUsingItem(EquipmentSlot.HAND); b.drawTicks = 1; return; }
        if (++b.drawTicks < 18) return;
        b.drawTicks = 0;
        m.clearActiveItem();
        double speed = b.tier == Bot.Tier.HARD ? 3.0 : 2.6;
        Location eye = m.getEyeLocation();
        double flight = dist / speed;
        Vector aim = t.getLocation().add(0, t.getHeight() * 0.6, 0).toVector().add(t.getVelocity().clone().multiply(flight)).subtract(eye.toVector());
        Vector v = aim.normalize().multiply(speed);
        v.setY(v.getY() + 0.025 * flight);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        v.add(new Vector(r.nextGaussian(), r.nextGaussian(), r.nextGaussian()).multiply(b.tier.aimError * speed));
        Arrow a = m.launchProjectile(Arrow.class, v);
        a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        a.setDamage(2.0 * b.tier.damage);
        // Stuck arrows would otherwise pile up for a minute each and lag big archer armies.
        Bukkit.getScheduler().runTaskLater(hb, a::remove, 100L);
                b.abilityCd = b.tier == Bot.Tier.HARD ? 14 : b.tier == Bot.Tier.NORMAL ? 22 : 34;
    }

    /** Wind-burst jump, then a smash that scales with fall distance like a real mace. */
    private void mace(Bot b, LivingEntity t, Vector to, double dist) {
        Mannequin m = b.body;
        if (b.smashing) {
            move(b, to, b.tier.speed * 1.2);
            if (!m.isOnGround() && m.getVelocity().getY() < 0 && dist <= 2.8) {
                float fall = m.getFallDistance();
                double bonus = Math.min(fall, 3) * 4 + Math.max(0, Math.min(fall - 3, 5)) * 2 + Math.max(0, fall - 8);
                hit(b, t, 6 + bonus, false);
                m.getWorld().spawnParticle(Particle.EXPLOSION, t.getLocation(), 1);
                                m.setFallDistance(0);
                b.smashing = false;
            } else if ((m.isOnGround() && m.getVelocity().getY() <= 0 && b.abilityCd < 50) || b.abilityCd <= 0) b.smashing = false;
            return;
        }
        if (m.isOnGround() && dist >= 3 && dist <= 9 && b.abilityCd <= 0 && m.hasLineOfSight(t)) {
            Vector v = to.clone().setY(0).normalize().multiply(0.45);
            v.setY(1.15);
            m.setVelocity(v);
            m.getWorld().spawnParticle(Particle.GUST_EMITTER_SMALL, m.getLocation(), 1);
            b.smashing = true;
            b.abilityCd = b.tier == Bot.Tier.HARD ? 50 : b.tier == Bot.Tier.NORMAL ? 70 : 100;
            return;
        }
        melee(b, t, to, dist, 3.0);
    }

    /** Spear lunge: a fast dash with longer reach; damage grows with speed. */
    private void spear(Bot b, LivingEntity t, Vector to, double dist) {
        Mannequin m = b.body;
        if (b.lunge > 0) {
            b.lunge--;
            if (!b.lungeHit && dist <= 4.5) {
                double speed = horizontal(m.getVelocity());
                hit(b, t, 4 + speed * 6, false);
                b.lungeHit = true;
            }
            return;
        }
        if (m.isOnGround() && dist >= 3 && dist <= 7 && b.abilityCd <= 0 && m.hasLineOfSight(t)) {
            Vector v = to.clone().setY(0).normalize().multiply(1.1);
            v.setY(0.15);
            m.setVelocity(v);
                        b.lunge = 8; b.lungeHit = false;
            b.abilityCd = b.tier == Bot.Tier.HARD ? 40 : b.tier == Bot.Tier.NORMAL ? 60 : 90;
            return;
        }
        melee(b, t, to, dist, 4.0);
    }

    /** Slayer / Null: semi-invisible, blinks behind the target and crits. */
    private void slayer(Bot b, LivingEntity t, Vector to, double dist) {
        Mannequin m = b.body;
        if (b.abilityCd <= 0 && dist > 3 && dist < 20) {
            Vector back = t.getLocation().getDirection().setY(0);
            if (back.lengthSquared() < 1e-4) back = to.clone().setY(0);
            Location behind = t.getLocation().subtract(back.normalize().multiply(3.5));
            behind.setY(BotMods.standY(behind, t.getLocation().getY()));
            if (behind.getY() >= t.getLocation().getY() - 4 && !behind.getBlock().getType().isSolid() && !behind.clone().add(0, 1, 0).getBlock().getType().isSolid()) {
                m.getWorld().spawnParticle(Particle.PORTAL, m.getLocation().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.5);
                m.teleport(behind);
                b.critWindow = 12;
                b.attackCd = Math.min(b.attackCd, 3);
            }
            b.abilityCd = b.tier == Bot.Tier.HARD ? 60 : b.tier == Bot.Tier.NORMAL ? 90 : 140;
        }
        melee(b, t, to, dist, 3.0);
    }

    private void gapple(Bot b) {
        Mannequin m = b.body;
        m.setHealth(Math.min(m.getHealth() + 4, m.getAttribute(Attribute.MAX_HEALTH).getValue()));
        m.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 2400, 0));
        m.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 100, 1));
                b.gappleCd = b.tier == Bot.Tier.HARD ? 200 : 400;
    }

    // ---------------- mirror bots ----------------

    public static Location formationSpot(Player owner, double[] slot) {
        double yaw = Math.toRadians(owner.getLocation().getYaw());
        Vector forward = new Vector(-Math.sin(yaw), 0, Math.cos(yaw)), right = new Vector(-forward.getZ(), 0, forward.getX());
        return owner.getLocation().add(right.multiply(slot[0])).add(forward.multiply(slot[1]));
    }

    /** While being shown: keep the player company at sparring distance, moving a little so there is something to hit. */
    private void spar(Bot b) {
        Player p = b.mimic.creator == null ? null : Bukkit.getPlayer(b.mimic.creator);
        Mannequin m = b.body;
        if (p == null || !p.getWorld().equals(m.getWorld())) return;
        Vector to = p.getLocation().toVector().subtract(m.getLocation().toVector());
        double dist = to.length();
        if (dist > 40) { m.teleport(p.getLocation()); return; }
        face(m, p.getEyeLocation());
        if (dist > 4) move(b, to, b.tier.speed * 0.8);
        else if (dist < 3 && b.guard && b.arch != Bot.Arch.NULL) strafe(b, to, 0.12);
        else if (dist < 6) strafe(b, to, 0.1);
    }

    /** Damage of a held item, including Sharpness. */
    public static double attackDamage(ItemStack i) {
        if (i == null) return 1;
        String n = i.getType().name();
        double base = 1;
        int tier = n.startsWith("NETHERITE") ? 4 : n.startsWith("DIAMOND") ? 3 : n.startsWith("IRON") ? 2 : n.startsWith("STONE") || n.startsWith("COPPER") ? 1 : 0;
        if (n.endsWith("_SWORD")) base = 4 + tier;
        else if (n.endsWith("_AXE")) base = tier == 4 ? 10 : tier >= 1 ? 9 : 7;
        else if (n.equals("MACE")) base = 6;
        else if (n.equals("TRIDENT") || n.endsWith("_SPEAR")) base = 6;
        int sharp = i.getEnchantmentLevel(Enchantment.SHARPNESS);
        return base + (sharp > 0 ? 0.5 * sharp + 0.5 : 0);
    }

    private void hold(Bot b, ItemStack item) {
        if (item == null) return;
        ItemStack now = b.body.getEquipment().getItemInMainHand();
        if (!now.isSimilar(item)) b.body.getEquipment().setItemInMainHand(item.clone());
    }

    /** Fights the way its player does, with their gear. */
    private void mimic(Bot b, LivingEntity t, Vector to, double dist) {
        Mimic x = b.mimic;
        PlayStyle.Profile p = x.profile;
        Mannequin m = b.body;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (x.pearlCd > 0) x.pearlCd--;
        if (m.getHealth() <= p.healAt() && x.gapples > 0 && b.gappleCd <= 0) { gapple(b); x.gapples--; b.gappleCd = 100; }
        if (p.pearlAt() > 0 && x.pearls > 0 && x.pearlCd <= 0 && dist >= Math.max(8, p.pearlAt() * 0.8) && dist <= 48) {
            x.pearls--;
            x.pearlCd = 60;
            Vector aim = to.clone().add(new Vector(0, dist * 0.18, 0)).normalize().multiply(1.6);
            m.swingMainHand();
            EnderPearl pearl = m.launchProjectile(EnderPearl.class, aim);
            Location land = t.getLocation().subtract(to.clone().setY(0).normalize().multiply(2));
            Bukkit.getScheduler().runTaskLater(hb, () -> {
                pearl.remove();
                if (b.body.isValid() && !land.getBlock().getType().isSolid()) b.body.teleport(land);
            }, Math.max(6, (long) (dist / 1.6)));
            return;
        }
        ItemStack ranged = x.find("BOW");
        if (ranged != null && dist > 9 && dist < 32 && x.kit.count(Material.ARROW) + x.kit.count(Material.SPECTRAL_ARROW) + x.kit.count(Material.TIPPED_ARROW) > 0) {
            hold(b, ranged);
            archer(b, t, to, dist);
            return;
        }
        ItemStack weapon = x.find("_SWORD", "MACE", "_AXE", "TRIDENT", "_SPEAR");
        if (!p.weapon().isEmpty()) { ItemStack favourite = x.find(p.weapon()); if (favourite != null) weapon = favourite; }
        // An axe against a raised shield, as a player would.
        if (t instanceof HumanEntity h && h.isBlocking() && x.find("_AXE") != null) weapon = x.find("_AXE");
        hold(b, weapon != null ? weapon : x.kit.holding());

        double reach = p.reach(), speed = 0.24 + 0.07 * p.sprintRate();
        if (dist > Math.max(reach - 0.3, p.preferred())) move(b, to, speed);
        else if (dist < p.preferred() - 0.9) move(b, to.clone().multiply(-1), speed * 0.7);
        else if (r.nextDouble() < p.strafe()) {
            if (--b.strafeTimer <= 0) { b.strafeDir = -b.strafeDir; b.strafeTimer = p.strafeSwitch() + r.nextInt(4); }
            Vector side = new Vector(-to.getZ(), 0, to.getX());
            if (side.lengthSquared() > 1e-4) move(b, side.normalize().multiply(b.strafeDir), speed * 0.8);
        }
        if (x.winds > 0 && p.windRate() > 0 && m.isOnGround() && dist >= 3 && dist <= 8 && r.nextDouble() < p.windRate() / 1200) {
            x.winds--;
            m.setVelocity(to.clone().setY(0).normalize().multiply(0.4).setY(1.0));
        }
        if (m.isOnGround() && r.nextDouble() < p.jumpRate() / 20) { Vector v = m.getVelocity(); v.setY(0.42); m.setVelocity(v); }
        if (b.blockTicks == 0 && b.shieldOff <= 0 && dist < 4.5 && b.attackCd > 5 && r.nextDouble() < p.blockRate() / 6
                && m.getEquipment().getItemInOffHand().getType() == Material.SHIELD) {
            m.startUsingItem(EquipmentSlot.OFF_HAND);
            b.blockTicks = 8;
        }
        if (dist > reach || b.attackCd > 0 || !m.hasLineOfSight(t)) return;
        boolean falling = !m.isOnGround() && m.getVelocity().getY() < -0.05;
        if (!falling && x.critJump == 0 && m.isOnGround() && r.nextDouble() < p.critRate()) {
            Vector v = m.getVelocity(); v.setY(0.42); m.setVelocity(v);
            x.critJump = 1;
            return;
        }
        // Waiting to come down for the crit.
        if (x.critJump > 0 && !falling && x.critJump++ < 10) return;
        x.critJump = 0;
        ItemStack held = m.getEquipment().getItemInMainHand();
        double damage = attackDamage(held);
        if (held.getType() == Material.MACE && falling) damage += Math.min(m.getFallDistance(), 8) * 3;
        // Spam clicking does less, as it does for players.
        double charge = Math.min(1, p.attackTicks() / (held.getType().name().endsWith("_AXE") ? 20.0 : 12.0));
        m.swingMainHand();
        t.damage(damage * (0.2 + 0.8 * charge * charge) * (falling ? 1.5 : 1), m);
        int fire = held.getEnchantmentLevel(Enchantment.FIRE_ASPECT);
        if (fire > 0) t.setFireTicks(Math.max(t.getFireTicks(), fire * 80));
        if (b.blockTicks > 0) { m.clearActiveItem(); b.blockTicks = 0; }
        b.attackCd = p.attackTicks();
    }

    // ---------------- events ----------------

    /** Takes on e for the owner, if it may be fought at all. */
    private void defend(Bot b, LivingEntity e) {
        UUID before = b.provoker;
        b.provoker = e.getUniqueId();
        if (enemy(b, e)) b.target = e;
        else b.provoker = before;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void damaged(EntityDamageByEntityEvent e) {
        Bot b = get(e.getEntity());
        if (b != null) {
            Entity src = e.getDamager() instanceof Projectile p && p.getShooter() instanceof Entity sh ? sh : e.getDamager();
            // No friendly fire: archer lines and sweeps must not wipe out their own army.
            Bot mate = get(src);
            if (mate != null && mate != b && b.team != null && b.team.equals(mate.team)) { e.setCancelled(true); return; }
            if (b.blocking() && src instanceof LivingEntity le) {
                Vector facing = b.body.getLocation().getDirection().setY(0);
                Vector toAttacker = le.getLocation().toVector().subtract(b.body.getLocation().toVector()).setY(0);
                if (facing.lengthSquared() > 0 && toAttacker.lengthSquared() > 0 && facing.normalize().dot(toAttacker.normalize()) > 0.3) {
                    e.setCancelled(true);
                    if (le instanceof Player pl && pl.getInventory().getItemInMainHand().getType().name().endsWith("_AXE")) {
                        b.shieldOff = 100; b.blockTicks = 0; b.body.clearActiveItem();
                        }
                    return;
                }
            }
            if (src instanceof LivingEntity le && enemy(b, le)) { b.target = le; b.provoker = le.getUniqueId(); }
            if (b.arch == Bot.Arch.TRADER) e.setCancelled(true);
        }
        // Defend owners: their bots go after whoever hit them.
        // Defend owners: their non-clown bots go after whoever hit them.
        if (e.getEntity() instanceof Player owner) {
            if (leaderHurtAt.size() > 512) leaderHurtAt.entrySet().removeIf(en -> counter - en.getValue() > 1200);
            leaderHurtAt.put(owner.getUniqueId(), counter);
            Entity src = e.getDamager() instanceof Projectile p && p.getShooter() instanceof Entity sh ? sh : e.getDamager();
            if (src instanceof LivingEntity le) for (Bot o : bots.values()) if (o.arch != Bot.Arch.CLOWN && o.arch != Bot.Arch.NULL && owner.getUniqueId().equals(o.owner) && o.target == null) defend(o, le);
        }
        // Guards join in when their owner attacks something (clowns and Null ignore allegiance and attack everyone without a Totem of Null).
        Entity hitter = e.getDamager() instanceof Projectile p && p.getShooter() instanceof Entity sh ? sh : e.getDamager();
        if (hitter instanceof Player owner && e.getEntity() instanceof LivingEntity victim)
            for (Bot o : bots.values()) if (o.arch != Bot.Arch.CLOWN && o.arch != Bot.Arch.NULL && o.guard && owner.getUniqueId().equals(o.owner)) defend(o, victim);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void anyDamage(EntityDamageEvent e) {
        Bot b = get(e.getEntity());
        if (b == null) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL) { e.setCancelled(true); return; }
        if (b.totems > 0 && e.getFinalDamage() >= b.body.getHealth()) {
            e.setCancelled(true);
            b.totems--;
            b.body.setHealth(1);
            b.body.playEffect(EntityEffect.PROTECTED_FROM_DEATH);
            b.body.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1));
            b.body.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 100, 1));
            b.body.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 800, 0));
                    }
    }

    /** Hard bots (and some normal ones) raise their shield when a nearby enemy swings at them. */
    @EventHandler
    public void swing(PlayerAnimationEvent e) {
        Player p = e.getPlayer();
        for (Entity n : p.getNearbyEntities(5, 3, 5)) {
            Bot b = get(n);
            if (b == null || b.dummy || b.shieldOff > 0 || b.blockTicks > 0 || !enemy(b, p)) continue;
            // Only bots that actually hold a shield can raise one; mirrors do it as often as their player did.
            if (b.body.getEquipment().getItemInOffHand().getType() != Material.SHIELD) continue;
            if (b.mimic != null ? b.mimic.learning || ThreadLocalRandom.current().nextDouble() > Math.min(1, b.mimic.profile.blockRate() * 4) : !b.hasShield()) continue;
            if (b.tier == Bot.Tier.NORMAL && ThreadLocalRandom.current().nextDouble() > 0.4) continue;
            Vector look = p.getLocation().getDirection();
            Vector toBot = b.body.getLocation().toVector().subtract(p.getLocation().toVector()).normalize();
            if (look.dot(toBot) < 0.7) continue;
            b.target = p;
            face(b.body, p.getEyeLocation());
            b.body.startUsingItem(EquipmentSlot.OFF_HAND);
            b.blockTicks = 10;
        }
    }

    /** Hard bots chase pearls: they follow the thrower to where the pearl landed after its flight time. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pearl(PlayerTeleportEvent e) {
        if (e.getCause() != PlayerTeleportEvent.TeleportCause.ENDER_PEARL || e.getTo() == null) return;
        Location land = e.getTo().clone();
        for (Bot b : bots.values()) {
            if (b.tier != Bot.Tier.HARD || !e.getPlayer().equals(b.target) || !b.body.getWorld().equals(land.getWorld())) continue;
            double d = b.body.getLocation().distance(land);
            if (d < 8 || d > 60) continue;
            b.body.swingMainHand();
                        Location from = b.body.getLocation();
            Bukkit.getScheduler().runTaskLater(hb, () -> {
                if (!b.body.isValid()) return;
                Location to = land.clone().add(ThreadLocalRandom.current().nextDouble(-1.5, 1.5), 0, ThreadLocalRandom.current().nextDouble(-1.5, 1.5));
                if (to.getBlock().getType().isSolid()) to = land.clone();
                b.body.getWorld().spawnParticle(Particle.PORTAL, from, 20);
                b.body.teleport(to);
                            }, Math.max(8, (long) (d / 1.5)));
        }
    }

    @EventHandler
    public void death(EntityDeathEvent e) {
        Bot b = get(e.getEntity());
        if (b == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        bots.remove(b.body.getUniqueId());
        order.remove(b);
    }

    @EventHandler(ignoreCancelled = true)
    public void trade(PlayerInteractEntityEvent e) {
        Bot b = get(e.getRightClicked());
        if (b == null || b.arch != Bot.Arch.TRADER) return;
        e.setCancelled(true);
        List<MerchantRecipe> list = new ArrayList<>();
        list.add(recipe(new ItemStack(Material.ENDER_PEARL, 4), new ItemStack(Material.EMERALD, 8)));
        list.add(recipe(new ItemStack(Material.WIND_CHARGE, 16), new ItemStack(Material.EMERALD, 6)));
        list.add(recipe(new ItemStack(Material.TOTEM_OF_UNDYING), new ItemStack(Material.EMERALD, 24)));
        list.add(recipe(new ItemStack(Material.NETHERITE_SCRAP), new ItemStack(Material.DIAMOND, 6)));
        list.add(recipe(new ItemStack(Material.CRYING_OBSIDIAN, 8), new ItemStack(Material.EMERALD, 4)));
        for (Map.Entry<String, java.util.function.Supplier<ItemStack>> g : hb.givers.entrySet())
            if (g.getKey().startsWith("unstable_strike")) list.add(recipe(g.getValue().get(), new ItemStack(Material.NETHER_STAR), new ItemStack(Material.EMERALD_BLOCK, 16)));
        list.removeIf(r -> hb.bans.banned(r.getResult().getType()));
        if (dev.arena.homebase.core.Platform.CARDBOARD) { shop(e.getPlayer(), list); return; }
        Merchant merchant = Bukkit.createMerchant(vanillaLook ? Component.text("Unstable Trader") : Component.text("Unstable Trader", Ui.mode("unstable")));
        merchant.setRecipes(list);
        e.getPlayer().openMerchant(merchant, true);
    }

    /** Cardboard has no plugin merchants, so there the trader is a chest: click an offer to pay for it. */
    private static final class Shop implements InventoryHolder {
        final List<MerchantRecipe> offers;
        Inventory inv;
        Shop(List<MerchantRecipe> offers) { this.offers = offers; }
        @Override public Inventory getInventory() { return inv; }
    }

    private void shop(Player p, List<MerchantRecipe> offers) {
        Shop shop = new Shop(offers);
        shop.inv = dev.arena.homebase.core.Platform.inventory(shop, 18, vanillaLook ? Component.text("Unstable Trader") : Component.text("Unstable Trader", Ui.mode("unstable")));
        for (int n = 0; n < offers.size() && n < 18; n++) {
            ItemStack shown = offers.get(n).getResult().clone();
            var meta = shown.getItemMeta();
            List<Component> lore = new ArrayList<>();
            for (ItemStack cost : offers.get(n).getIngredients()) lore.add(Component.text("Costs " + cost.getAmount() + " " + cost.getType().name().toLowerCase(Locale.ROOT).replace('_', ' '), Ui.GREY));
            meta.lore(lore);
            shown.setItemMeta(meta);
            shop.inv.setItem(n, shown);
        }
        p.openInventory(shop.inv);
    }

    @EventHandler
    public void buy(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Shop shop)) return;
        e.setCancelled(true);
        int n = e.getRawSlot();
        if (n < 0 || n >= shop.offers.size() || !(e.getWhoClicked() instanceof Player p)) return;
        MerchantRecipe offer = shop.offers.get(n);
        for (ItemStack cost : offer.getIngredients())
            if (!p.getInventory().containsAtLeast(new ItemStack(cost.getType()), cost.getAmount())) { Ui.err(p, "You can't afford that."); return; }
        for (ItemStack cost : offer.getIngredients()) p.getInventory().removeItem(new ItemStack(cost.getType(), cost.getAmount()));
        p.getInventory().addItem(offer.getResult().clone()).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
    }

    private static MerchantRecipe recipe(ItemStack result, ItemStack... cost) {
        MerchantRecipe r = new MerchantRecipe(result, 9999);
        for (ItemStack c : cost) r.addIngredient(c);
        return r;
    }

    public void shutdown() {
        removeAll();
        if (task != null) task.cancel();
        HandlerList.unregisterAll(this);
        listening = false;
    }
}
