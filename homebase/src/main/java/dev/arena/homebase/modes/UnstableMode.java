package dev.arena.homebase.modes;

import dev.arena.homebase.bots.Bot;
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
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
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
    /** Owner -> their Null (a Homebase bot, or a VexBot bot's name). */
    private final Map<UUID, Object> nulls = new HashMap<>();

    @Override protected void onStart() {
        giver("unstable_strike_nuke", () -> rod("nuke", "Orbital Strike: Nuke", "Rings of TNT fall and blow up together"));
        giver("unstable_strike_stab", () -> rod("stab", "Orbital Strike: Stab", "A column of TNT drills straight down"));
        giver("unstable_strike_dogs", () -> rod("dogs", "Orbital Strike: Dogs", i("dogs") + " armoured wolves drop in"));
        giver("unstable_totem_of_null", UnstableMode::totem);
        for (Cannons.Info c : Cannons.ALL) giver("unstable_cannon_" + c.kind(), () -> rod(c.kind(), c.name(), c.lore()));
        cannons = new Cannons(hb, this::later, temp);
        sub("unstable", (s, a) -> {
            String what = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
            switch (what) {
                case "trader" -> { Player p = Ui.player(s); hb.bots.spawn(p.getLocation(), Bot.Arch.TRADER, Bot.Tier.NORMAL, null, null, "Unstable Trader"); Ui.ok(s, "Trader spawned."); }
                case "cannons" -> {
                    Player p = Ui.player(s);
                    for (String g : new ArrayList<>(hb.givers.keySet()))
                        if (g.startsWith("unstable_strike_") || g.startsWith("unstable_cannon_"))
                            p.getInventory().addItem(hb.givers.get(g).get()).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
                    Ui.ok(s, "You got one of every strike and cannon rod.");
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
        for (UUID o : new ArrayList<>(nulls.keySet())) retire(o, false);
    }

    private ItemStack rod(String kind, String name, String lore) {
        return SmpItems.make(Material.FISHING_ROD, false, "unstable_strike:" + kind, name, Ui.mode("unstable"), lore, "Cast at a block up to 100 away. One use.");
    }

    /** A vanilla Totem of Undying with Curse of Vanishing and one Null charge. */
    public static ItemStack totem() {
        ItemStack i = SmpItems.make(Material.TOTEM_OF_UNDYING, true, "unstable_totem_of_null", "Totem of Null", Ui.mode("unstable"),
            "Carry it: Null comes to guard you.", "When this totem pops, Null leaves.", "One summon per totem.");
        ItemMeta m = i.getItemMeta();
        m.addEnchant(Enchantment.VANISHING_CURSE, 1, true);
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
        return "Unstable: orbital strike rods are one-use: cast at a block up to 100 blocks away. Nuke (cooldown " + i("nuke_cd") + "s), Stab (" + i("stab_cd")
            + "s) and Dogs (" + i("dogs_cd") + "s). The other cannon rods (pearl, wither, mob, arrow, wind) share the Stab cooldown. Null only comes through a Totem of Null: carry one and Null guards you until that totem pops (one summon per totem). The Unstable Trader swaps strikes for nether stars and emeralds. Maps may be open for exploring.";
    }
    @Override public List<String> state(Player p) {
        List<String> l = new ArrayList<>();
        for (String k : List.of("nuke", "stab", "dogs")) { long left = cooldownLeft(p, k); if (left > 0) l.add(k + " cooldown: " + left + "s"); }
        if (l.isEmpty()) l.add("Strikes: all ready");
        l.add(nulls.containsKey(p.getUniqueId()) ? "Null: guarding" : "Null: not summoned");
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
        if (target == null && !Cannons.AIMED.contains(kind)) { p.sendActionBar(Component.text("No block in range (100)", Ui.WARN)); return; }
        long left = cooldown(p, kind, i(strike ? kind + "_cd" : "stab_cd"));
        if (left > 0) { p.sendActionBar(Component.text(kind + " ready in " + left + "s", Ui.GREY)); return; }
        SmpItems.consumeOne(p, rod);
        Location at = target == null ? p.getLocation() : target.getLocation().add(0.5, 1, 0.5);
        switch (kind) {
            case "nuke" -> nuke(p, at);
            case "stab" -> stab(p, at);
            case "dogs" -> dogs(p, at);
            default -> cannons.fire(kind, p, at);
        }
        if (strike) Bukkit.getServer().sendMessage(Component.text(p.getName() + " called an orbital " + kind + " strike!", Ui.mode("unstable")));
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
        TNTPrimed t = l.getWorld().spawn(l, TNTPrimed.class, x -> {
            x.setFuseTicks(fuse);
            x.setSource(source);
            x.setVelocity(velocity);
            x.setMetadata("homebase_strike", new FixedMetadataValue(hb, true));
        });
        return t;
    }

    /**
     * Every charge is spawned in ONE tick, at the same height, with the same fuse and no random hop, so they all
     * land and explode on the same tick (Wemmbu-style rings). Strike explosions drop no items and break at most
     * 400 blocks each, which keeps the blast from lagging the server.
     */
    public List<TNTPrimed> nuke(Player p, Location at) {
        World w = at.getWorld();
        double top = Math.min(w.getMaxHeight() - 2, at.getY() + Strike.DROP);
        List<Strike.Charge> charges = Strike.nuke(i("nuke_tnt"), ThreadLocalRandom.current().nextLong());
        List<TNTPrimed> out = new ArrayList<>();
        w.playSound(at, Sound.ENTITY_WITHER_SPAWN, 3, 0.5f);
        w.spawnParticle(Particle.END_ROD, at.clone().add(0, 1, 0), 60, 0.4, 6, 0.4, 0.02);
        Runnable release = () -> {
            for (Strike.Charge c : charges)
                out.add(tnt(new Location(w, at.getX() + c.dx(), top, at.getZ() + c.dz()), Strike.FUSE, p, new Vector(c.vx(), 0, c.vz())));
        };
        if (p == null) release.run(); else later(10, release);
        return out;
    }

    /** Wemmbu's stab: a TNT every 2 blocks with a 1-tick fuse, two per tick from the top, stopping at obsidian-hard blocks. */
    private void stab(Player p, Location at) {
        World w = at.getWorld();
        List<Integer> ys = Strike.stab(at.getBlockY(), w.getMinHeight() + 1, i("stab_tnt"));
        w.playSound(at, Sound.ITEM_TRIDENT_THUNDER, 3, 0.7f);
        drill(p, w, at.getX(), at.getZ(), ys, 0);
    }
    private void drill(Player p, World w, double x, double z, List<Integer> ys, int from) {
        for (int n = from; n < Math.min(ys.size(), from + 2); n++) {
            Block b = w.getBlockAt((int) Math.floor(x), ys.get(n) - 1, (int) Math.floor(z));
            if (b.getType().getBlastResistance() >= 1200) return;
            tnt(new Location(w, x, ys.get(n), z), 1, p, new Vector());
        }
        if (from + 2 < ys.size()) later(1, () -> drill(p, w, x, z, ys, from + 2));
    }

    private void dogs(Player p, Location at) {
        int n = i("dogs");
        Player victim = null; double best = 400;
        for (Player o : at.getWorld().getPlayers()) if (!o.equals(p) && o.getGameMode() == GameMode.SURVIVAL) { double d = o.getLocation().distanceSquared(at); if (d < best) { best = d; victim = o; } }
        Player tgt = victim;
        for (int k = 0; k < n; k++) {
            Location l = at.clone().add(ThreadLocalRandom.current().nextDouble(-4, 4), 20 + k % 5, ThreadLocalRandom.current().nextDouble(-4, 4));
            later(1 + k / 10, () -> {
                Wolf wolf = l.getWorld().spawn(l, Wolf.class, w -> {
                    w.setTamed(true); w.setOwner(p);
                    w.getEquipment().setItem(EquipmentSlot.BODY, new ItemStack(Material.WOLF_ARMOR));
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
        if (e.blockList().size() > 400) e.blockList().subList(400, e.blockList().size()).clear();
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
        nulls.entrySet().removeIf(e -> e.getValue() instanceof Bot b && !b.body.isValid() || e.getValue() instanceof String n && Bukkit.getPlayerExact(n) == null && !hb.vex.names().contains(n));
    }

    private void summon(Player p) {
        Location at = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(-2));
        p.getWorld().strikeLightningEffect(at);
        p.getWorld().spawnParticle(Particle.PORTAL, at.clone().add(0, 1, 0), 80, 0.4, 1, 0.4, 0.8);
        String name = Names.nullName();
        String vex = hb.vex.active() ? hb.vex.spawn(name, at, Bot.Arch.NULL, Bot.Tier.HARD, p.getUniqueId()) : null;
        if (vex != null) nulls.put(p.getUniqueId(), vex);
        else {
            try {
                Bot b = hb.bots.spawn(at, Bot.Arch.NULL, Bot.Tier.HARD, "null-" + p.getName(), p.getUniqueId(), name);
                b.follow = true;
                b.guard = true;
                nulls.put(p.getUniqueId(), b);
            } catch (IllegalStateException ex) { p.sendActionBar(Component.text("Null can't come right now (bot limit)", Ui.WARN)); return; }
        }
        p.sendMessage(Component.text("Null " + name + " answers your Totem of Null. It guards you until the totem pops.", Ui.mode("unstable")));
    }

    /** Sends Null away. popped=true shows the Unstable-style "fell out of the world" line. */
    private void retire(UUID owner, boolean popped) {
        Object n = nulls.remove(owner);
        if (n == null) return;
        if (popped) Bukkit.getServer().sendMessage(Component.text("Null fell out of the world", Ui.GREY));
        if (n instanceof Bot b) { b.body.getWorld().spawnParticle(Particle.PORTAL, b.body.getLocation().add(0, 1, 0), 60, 0.3, 0.8, 0.3, 0.6); hb.bots.remove(b); }
        else if (n instanceof String name) hb.vex.kill(name);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pop(EntityResurrectEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getHand() == null || !nulls.containsKey(p.getUniqueId())) return;
        ItemStack it = p.getInventory().getItem(e.getHand());
        if (isTotem(it)) retire(p.getUniqueId(), true);
    }
    @EventHandler public void quit(PlayerQuitEvent e) { retire(e.getPlayer().getUniqueId(), false); }
    @EventHandler public void died(PlayerDeathEvent e) { retire(e.getEntity().getUniqueId(), false); }
}
