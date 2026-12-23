package dev.arena.homebase.modes;

import dev.arena.homebase.core.Platform;
import dev.arena.homebase.bots.Bot;
import dev.arena.homebase.bots.BotMods;
import dev.arena.homebase.bots.Names;
import dev.arena.homebase.core.Ui;
import dev.arena.homebase.modules.WorldMods;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.meta.MusicInstrumentMeta;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

/**
 * Unstable SMP (original Homebase take, inspired by the Unstable SMP): one-use orbital strike rods (nuke, stab,
 * dogs) plus the other cannons (see {@link Cannons}) with a 100-block reach, the Totem of Null (the only way to get Null), the Unstable Trader, bot armies and
 * the maps (via World › Broken worlds).
 */
public final class UnstableMode extends Mode {
    private final List<Entity> temp = new ArrayList<>();
    private Cannons cannons;
    private static final NamespacedKey USED = new NamespacedKey("homebase", "null_totem_used");
    /** How many Null answer a Totem of Null. */
    public static final int NULL_GUARD = 50;
    /** One player's Null: VexBot bots by name, or Homebase bots when VexBot isn't there. */
    private static final class Guard {
        final List<String> vex = new ArrayList<>();
        final List<Bot> own = new ArrayList<>();
        boolean arriving;
    }
    private final Map<UUID, Guard> nulls = new HashMap<>();

    @Override protected void onStart() {
        giver("unstable_strike_nuke", () -> rod("nuke", "Orbital Strike: Nuke", "Rings of TNT fall and blow up together"));
        giver("unstable_strike_stab", () -> rod("stab", "Orbital Strike: Stab", "A column of TNT drills straight down"));
        giver("unstable_strike_dogs", () -> rod("dogs", "Orbital Strike: Dogs", i("dogs") + " armoured wolves drop in"));
        giver("unstable_totem_of_null", UnstableMode::totem);
        giver("unstable_null_horn", UnstableMode::horn);
        for (Cannons.Info c : Cannons.ALL) giver("unstable_cannon_" + c.kind(), () -> rod(c.kind(), c.name(), c.lore()));
        cannons = new Cannons(hb, this::later, temp);
        sub("unstable", (s, a) -> {
            String what = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
            switch (what) {
                case "trader" -> { Player p = Ui.player(s); hb.bots.spawn(p.getLocation(), Bot.Arch.TRADER, Bot.Tier.NORMAL, null, null, "Unstable Trader"); Ui.ok(s, "Trader spawned."); }
                case "cannons" -> {
                    Player p = Ui.player(s);
                    for (String g : new ArrayList<>(hb.givers.keySet()))
                        if (g.startsWith("unstable_strike_") || g.startsWith("unstable_cannon_") || g.equals("unstable_null_horn"))
                            p.getInventory().addItem(hb.givers.get(g).get()).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
                    Ui.ok(s, "You got one of every strike and cannon rod, and a Null Horn.");
                }
                case "worlds" -> Ui.info(s, "Maps: " + WorldMods.BrokenWorlds.NAMES + (hb.modules.running("broken_worlds") ? " · /homebase worlds go <name>" : " · turn on World › Broken worlds first"));
                default -> Ui.info(s, "/homebase unstable cannons · trader · worlds   (items: /homebase give unstable_strike_…, unstable_cannon_…, unstable_totem_of_null)");
            }
        });
        every(20, this::checkTotems);
    }
    @Override protected void onStop() {
        for (Entity e : temp) if (e.isValid()) e.remove();
        temp.clear();
        for (UUID o : new ArrayList<>(nulls.keySet())) retire(o);
    }

    private ItemStack rod(String kind, String name, String lore) {
        ItemStack rod = SmpItems.make(Material.FISHING_ROD, false, "unstable_strike:" + kind, name, NamedTextColor.WHITE, lore, "Cast at a block up to 100 away. One use.");
        Damageable meta = (Damageable) rod.getItemMeta();
        meta.setDamage(Material.FISHING_ROD.getMaxDurability() - 1); // one durability left: a single shot
        rod.setItemMeta(meta);
        return rod;
    }

    /** A vanilla Totem of Undying with Curse of Vanishing and one Null charge. */
    public static ItemStack totem() {
        ItemStack i = SmpItems.make(Material.TOTEM_OF_UNDYING, true, "unstable_totem_of_null", "Totem of Null", Ui.mode("unstable"),
            "Carry it: " + NULL_GUARD + " Null come to guard you.", "When this totem pops, they leave.", "One summon per totem.");
        ItemMeta m = i.getItemMeta();
        m.addEnchant(Enchantment.VANISHING_CURSE, 1, true);
        i.setItemMeta(m);
        return i;
    }

    /** A Dream goat horn that calls your Null back to you. */
    public static ItemStack horn() {
        ItemStack i = SmpItems.make(Material.GOAT_HORN, false, "unstable_null_horn", "Null Horn", NamedTextColor.WHITE, "Blow it and your Null come to you.");
        MusicInstrumentMeta m = (MusicInstrumentMeta) i.getItemMeta();
        m.setInstrument(MusicInstrument.DREAM_GOAT_HORN);
        i.setItemMeta(m);
        return i;
    }

    /** Homebase's Totem of Null, or a Totem of Null from a kit (a totem with Curse of Vanishing named "Totem of Null"). */
    public static boolean isTotem(ItemStack i) {
        if (i == null || i.getType() != Material.TOTEM_OF_UNDYING) return false;
        if ("unstable_totem_of_null".equals(SmpItems.tag(i))) return true;
        if (!i.hasItemMeta() || !i.getItemMeta().hasEnchant(Enchantment.VANISHING_CURSE)) return false;
        Component name = i.getItemMeta().hasDisplayName() ? i.getItemMeta().displayName() : i.getItemMeta().hasItemName() ? i.getItemMeta().itemName() : null;
        return name != null && PlainTextComponentSerializer.plainText().serialize(name).toLowerCase(Locale.ROOT).contains("totem of null");
    }
    private static boolean used(ItemStack i) { return i.getItemMeta().getPersistentDataContainer().has(USED, PersistentDataType.BYTE); }

    @Override public String rules() {
        return "Unstable: strike and cannon rods have one use: cast at a block up to 100 blocks away. "
            + (i("nuke_cd") + i("stab_cd") + i("dogs_cd") == 0 ? "No cooldowns. " : "Cooldowns: Nuke " + i("nuke_cd") + "s, Stab " + i("stab_cd") + "s, Dogs " + i("dogs_cd") + "s. ")
            + "Null only come through a Totem of Null: carry one and " + NULL_GUARD + " Null guard you until that totem pops. Blow the Null Horn to call them, or send them with the Orbital Pearl Cannon. The Unstable Trader swaps strikes for nether stars and emeralds. Maps may be open for exploring.";
    }
    @Override public List<String> state(Player p) {
        List<String> l = new ArrayList<>();
        for (String k : List.of("nuke", "stab", "dogs")) { long left = cooldownLeft(p, k); if (left > 0) l.add(k + " cooldown: " + left + "s"); }
        if (l.isEmpty()) l.add("Strikes: all ready");
        Guard g = nulls.get(p.getUniqueId());
        l.add(g == null ? "Null: not summoned" : "Null guarding: " + (g.vex.size() + g.own.size()));
        return l;
    }

    // ---------------- strikes ----------------

    @EventHandler
    public void cast(PlayerFishEvent e) {
        if (e.getState() != PlayerFishEvent.State.FISHING) return;
        Player p = e.getPlayer();
        ItemStack rod = p.getInventory().getItemInMainHand();
        String tag = SmpItems.tag(rod);
        if (tag == null || !tag.startsWith("unstable_strike:")) { rod = p.getInventory().getItemInOffHand(); tag = SmpItems.tag(rod); }
        if (tag == null || !tag.startsWith("unstable_strike:")) return;
        e.setCancelled(true);
        String kind = tag.substring("unstable_strike:".length());
        boolean strike = kind.equals("nuke") || kind.equals("stab") || kind.equals("dogs");
        Block target = p.getTargetBlockExact(100);
        boolean quiet = Cannons.SILENT.contains(kind);
        if (target == null && quiet) return;
        if (target == null && !Cannons.AIMED.contains(kind)) { p.sendActionBar(Component.text("No block in range (100)", Ui.WARN)); return; }
        long left = strike ? cooldown(p, kind, i(kind + "_cd")) : 0; // strike cooldowns are 0 unless an admin sets one
        if (left > 0) { p.sendActionBar(Component.text(kind + " ready in " + left + "s", Ui.GREY)); return; }
        if (!quiet) SmpItems.consumeOne(p, rod);
        else SmpItems.consumeOne(p, rod);
        Location at = target == null ? p.getLocation() : target.getLocation().add(0.5, 1, 0.5);
        switch (kind) {
            case "nuke" -> nuke(p, at);
            case "stab" -> stab(p, at);
            case "dogs" -> dogs(p, at);
            default -> cannons.fire(kind, p, at);
        }
    }

    @EventHandler
    public void pearlLands(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof EnderPearl pearl) || !pearl.hasMetadata(Cannons.PEARL)) return;
        e.setCancelled(true);
        Player p = Bukkit.getPlayer(UUID.fromString(pearl.getMetadata(Cannons.PEARL).get(0).asString()));
        Location to = pearl.getLocation();
        pearl.remove();
        temp.remove(pearl);
        if (p == null || p.isDead() || !p.getWorld().equals(to.getWorld())) return;
        to.setYaw(p.getLocation().getYaw());
        to.setPitch(p.getLocation().getPitch());
        p.teleport(to.add(0, 0.2, 0), PlayerTeleportEvent.TeleportCause.PLUGIN);
        p.setFallDistance(0);
    }

    private TNTPrimed tnt(Location l, int fuse, Player source, Vector velocity) {
        TNTPrimed t = Platform.spawn(l, TNTPrimed.class, x -> {
            x.setFuseTicks(fuse);
            x.setSilent(true);
            x.setSource(source);
            x.setVelocity(velocity);
            x.setMetadata("homebase_strike", new FixedMetadataValue(hb, true));
        });
        return t;
    }

    /** Ticks between reeling in the rod and the cannon firing. */
    private static final int CHARGE = 30;

    /**
     * Fires like a real TNT cannon: after a short charge-up every charge leaves one point high above the target in
     * the same tick and arcs outwards under normal TNT physics, so the rings open up on the way down and all land
     * and explode together. Strike explosions drop no items and break at most 400 blocks each, to limit lag.
     */
    public List<TNTPrimed> nuke(Player p, Location at) {
        World w = at.getWorld();
        double top = Math.min(Platform.maxY(w) - 2, at.getY() + Strike.DROP);
        int fall = Strike.fallTicks(Math.max(1, top - at.getY()));
        List<Strike.Charge> charges = Strike.nuke(i("nuke_tnt"), ThreadLocalRandom.current().nextLong());
        List<TNTPrimed> out = new ArrayList<>();
        Runnable release = () -> {
            w.spawnParticle(Particle.LARGE_SMOKE, new Location(w, at.getX(), top, at.getZ()), 60, 1.5, 1, 1.5, 0.05);
            for (Strike.Charge c : charges) {
                double distance = Math.hypot(c.dx(), c.dz()), speed = distance == 0 ? 0 : Strike.launchSpeed(distance, fall) / distance;
                out.add(tnt(new Location(w, at.getX(), top, at.getZ()), fall + 4, p, new Vector(c.dx() * speed, 0, c.dz() * speed)));
            }
        };
        if (p == null) release.run(); else later(CHARGE, release);
        return out;
    }

    /**
     * Clean laser-straight Wemmbu Stab Shot: exact block-centered silent beam drops straight down
     * from the sky with zero horizontal drift, then carves a crisp 3x3 vertical shaft down to bedrock/obsidian.
     */
    private void stab(Player p, Location at) {
        World w = at.getWorld();
        if (w == null) return;
        int bx = at.getBlockX();
        int bz = at.getBlockZ();
        double cx = bx + 0.5;
        double cz = bz + 0.5;
        int startY = at.getBlockY();
        int minY = w.getMinHeight() + 1;
        List<Integer> ys = Strike.stab(startY, minY, i("stab_tnt"));
        double top = Math.min(Platform.maxY(w) - 2, startY + Strike.DROP);
        int beamTicks = 18;
        later(CHARGE, () -> {
            // Crisp vertical sky laser column falling straight into the target block center.
            for (int t = 0; t < beamTicks; t++) {
                int step = t;
                later(step, () -> {
                    double frac = (double) step / beamTicks;
                    double y = top - (top - startY) * frac;
                    w.spawnParticle(Particle.END_ROD, new Location(w, cx, y, cz), 6, 0.08, 1.4, 0.08, 0.0);
                    w.spawnParticle(Particle.SMOKE, new Location(w, cx, y + 1.0, cz), 4, 0.1, 0.8, 0.1, 0.01);
                });
            }
            // Centered silent pilot charge that lands dead-on (zero horizontal wobble).
            tnt(new Location(w, cx, top, cz), beamTicks, p, new Vector(0, -(top - startY) / beamTicks, 0));
            later(beamTicks, () -> drill(p, w, bx, bz, ys, 0));
        });
    }
    private void drill(Player p, World w, int bx, int bz, List<Integer> ys, int from) {
        double cx = bx + 0.5, cz = bz + 0.5;
        int end = Math.min(ys.size(), from + 4);
        for (int n = from; n < end; n++) {
            int y = ys.get(n);
            Block center = w.getBlockAt(bx, y - 1, bz);
            if (dev.arena.homebase.core.Platform.blastResistance(center.getType()) >= 1200) return;
            // Carve a razor-clean 3x3 vertical shaft down through non-obsidian blocks (no ugly jagged overhangs).
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        Block b = w.getBlockAt(bx + dx, y + dy, bz + dz);
                        if (!b.getType().isAir() && dev.arena.homebase.core.Platform.blastResistance(b.getType()) < 1200) {
                            b.setType(Material.AIR, false);
                        }
                    }
                }
            }
            if (n % 2 == 0) {
                tnt(new Location(w, cx, y, cz), 1, p, new Vector(0, -0.4, 0));
                // 10x punch: extra silent downward blast ring every 8 vertical blocks while keeping the shaft razor-clean.
                if (n % 8 == 0) {
                    w.createExplosion(cx, y, cz, 8.0f, false, true, p);
                }
            }
            w.spawnParticle(Particle.EXPLOSION, new Location(w, cx, y, cz), 1, 0.3, 0.3, 0.3, 0.0);
        }
        if (end < ys.size()) later(1, () -> drill(p, w, bx, bz, ys, end));
    }

    private void dogs(Player p, Location at) {
        int n = Math.min(200, i("dogs") * 2);
        Player victim = null; double best = 400;
        for (Player o : at.getWorld().getPlayers()) if (!o.equals(p) && o.getGameMode() == GameMode.SURVIVAL) { double d = o.getLocation().distanceSquared(at); if (d < best) { best = d; victim = o; } }
        Player tgt = victim;
        for (int k = 0; k < n; k++) {
            Location l = at.clone().add(ThreadLocalRandom.current().nextDouble(-6, 6), 20 + k % 5, ThreadLocalRandom.current().nextDouble(-6, 6));
            later(1 + k / 12, () -> {
                Wolf wolf = Platform.spawn(l, Wolf.class, w -> {
                    w.setSilent(true);
                    w.setTamed(true); w.setOwner(p);
                    w.getEquipment().setItem(EquipmentSlot.BODY, new ItemStack(Material.WOLF_ARMOR));
                    w.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.STRENGTH, 20 * 60, 4, false, false));
                    w.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SPEED, 20 * 60, 2, false, false));
                    w.setRemoveWhenFarAway(true);
                    w.setPersistent(false);
                });
                if (tgt != null && tgt.isOnline()) { wolf.setAngry(true); wolf.setTarget(tgt); }
                temp.add(wolf);
                later(20 * 60, () -> { if (wolf.isValid()) wolf.remove(); temp.remove(wolf); });
            });
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void explode(EntityExplodeEvent e) {
        if (!e.getEntity().hasMetadata("homebase_strike")) return;
        e.setYield(0f);
        int cap = e.getEntity() instanceof WitherSkull ? 4000 : 400;
        if (e.blockList().size() > cap) e.blockList().subList(cap, e.blockList().size()).clear();
    }

    /** The wither cannon's skulls hit far harder than a normal blue skull. */
    @EventHandler(ignoreCancelled = true)
    public void prime(ExplosionPrimeEvent e) {
        if (e.getEntity() instanceof WitherSkull s && s.hasMetadata("homebase_strike")) e.setRadius(Cannons.SKULL_POWER);
    }

    /** Cannon arrows ignore the short immunity after a hit, so a volley lands every arrow (and pops totems). */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void arrowHits(ProjectileHitEvent e) {
        if (e.getEntity().hasMetadata(Cannons.ARROW) && e.getHitEntity() instanceof LivingEntity target && target.isValid()) target.setNoDamageTicks(0);
    }

    // ---------------- Null Horn ----------------

    @EventHandler
    public void blow(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        if (!"unstable_null_horn".equals(SmpItems.tag(e.getItem())) || p.hasCooldown(Material.GOAT_HORN)) return;
        Guard g = nulls.get(p.getUniqueId());
        if (g == null) { p.sendActionBar(Component.text("No Null to call: carry a Totem of Null first", Ui.WARN)); return; }
        gather(p, g);
    }

    /** Teleports the Null around their owner and puts them back on guard. */
    private void gather(Player p, Guard g) {
        int n = 0;
        for (String name : g.vex) {
            Player bot = Bukkit.getPlayerExact(name);
            if (bot == null) continue;
            bot.teleport(around(p, n++));
            bot.setFallDistance(0);
            hb.vex.follow(name, p);
        }
        for (Bot b : g.own) {
            if (!b.body.isValid()) continue;
            b.body.teleport(around(p, n++));
            b.follow = true;
            b.guard = true;
            b.target = null;
        }
    }

    /** Spots in open rings around the player with generous personal breathing space. */
    private Location around(Player p, int n) {
        double angle = n * Math.PI * 2 / 8 + (n / 8) * 0.4, radius = 6.0 + 2.2 * (n / 8);
        Location l = p.getLocation().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
        l.setY(BotMods.standY(l, p.getLocation().getY()));
        return l;
    }

    // ---------------- Totem of Null ----------------

    /** Players carrying an unused Totem of Null get their Null (the charge is spent on the totem item). */
    private void checkTotems() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (nulls.containsKey(p.getUniqueId()) || p.isDead() || (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) || hb.vex.isVexBot(p)) continue;
            ItemStack[] inv = p.getInventory().getContents();
            for (int slot = 0; slot < inv.length; slot++) {
                ItemStack it = inv[slot];
                if (!isTotem(it) || used(it)) continue;
                ItemMeta m = it.getItemMeta();
                m.getPersistentDataContainer().set(USED, PersistentDataType.BYTE, (byte) 1);
                it.setItemMeta(m);
                p.getInventory().setItem(slot, it);
                summon(p);
                break;
            }
        }
        nulls.values().removeIf(g -> {
            g.own.removeIf(b -> !b.body.isValid());
            g.vex.removeIf(n -> !hb.vex.names().contains(n) || Bukkit.getPlayerExact(n) == null);
            return !g.arriving && g.own.isEmpty() && g.vex.isEmpty();
        });
    }

    private void summon(Player p) {
        Guard g = new Guard();
        UUID owner = p.getUniqueId();
        nulls.put(owner, g);
        Vector look = p.getLocation().getDirection().setY(0);
        Vector side = look.lengthSquared() < 1e-6 ? new Vector(1, 0, 0) : new Vector(-look.getZ(), 0, look.getX()).normalize();
        Location at = p.getLocation().add(side.multiply(3));
        p.getWorld().spawnParticle(Particle.PORTAL, at.clone().add(0, 1, 0), 120, 0.6, 1, 0.6, 0.8);
        if (!Arrays.stream(p.getInventory().getContents()).anyMatch(i -> "unstable_null_horn".equals(SmpItems.tag(i)))) p.getInventory().addItem(horn());
        if (!hb.vex.active()) { ownNulls(p, g); return; }
        g.arriving = true;
        hb.vex.nulls(at, NULL_GUARD, owner, true, names -> {
            g.arriving = false;
            if (nulls.get(owner) != g || !p.isOnline()) { names.forEach(hb.vex::kill); return; }
            g.vex.addAll(names);
            if (!names.isEmpty()) { gather(p, g); return; }
            // VexBot had no room for a portal: bring the Null in one by one instead.
            for (int k = 0; k < NULL_GUARD; k++) {
                String n = hb.vex.spawn(Names.nullName(), around(p, k), Bot.Arch.NULL, Bot.Tier.HARD, owner);
                if (n != null) g.vex.add(n);
            }
            if (g.vex.isEmpty()) ownNulls(p, g);
        });
    }

    private void ownNulls(Player p, Guard g) {
        for (int k = 0; k < NULL_GUARD; k++) {
            try {
                Bot b = hb.bots.spawn(around(p, k), Bot.Arch.NULL, Bot.Tier.HARD, "null-" + p.getName(), p.getUniqueId(), Names.nullName());
                b.follow = true;
                b.guard = true;
                g.own.add(b);
            } catch (IllegalStateException ex) { p.sendActionBar(Component.text("Only " + k + " Null could come (bot limit)", Ui.WARN)); return; }
        }
    }

    /** Sends the Null away, without any chat message. */
    private void retire(UUID owner) {
        Guard g = nulls.remove(owner);
        if (g == null) return;
        for (Bot b : g.own) {
            if (b.body.isValid()) b.body.getWorld().spawnParticle(Particle.PORTAL, b.body.getLocation().add(0, 1, 0), 30, 0.3, 0.8, 0.3, 0.6);
            hb.bots.remove(b);
        }
        g.vex.forEach(hb.vex::kill);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pop(EntityResurrectEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getHand() == null || !nulls.containsKey(p.getUniqueId())) return;
        ItemStack it = p.getInventory().getItem(e.getHand());
        if (isTotem(it)) retire(p.getUniqueId());
    }
    @EventHandler public void quit(PlayerQuitEvent e) { retire(e.getPlayer().getUniqueId()); }
    @EventHandler public void died(PlayerDeathEvent e) { retire(e.getEntity().getUniqueId()); }
}
