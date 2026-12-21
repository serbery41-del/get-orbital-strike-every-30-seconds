package dev.arena.homebase.modes;

import dev.arena.homebase.bots.Bot;
import dev.arena.homebase.core.Ui;
import dev.arena.homebase.modules.WorldMods;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;

/**
 * Unstable SMP (original Homebase take, inspired by the Unstable SMP's orbital strikes): one-use strike rods
 * (nuke, stab, dogs) with a 100-block reach, the Null Horn that summons a temporary Null, the Unstable Trader,
 * bot armies and three broken worlds (via World › Broken worlds).
 */
public final class UnstableMode extends Mode {
    private final List<Entity> temp = new ArrayList<>();

    @Override protected void onStart() {
        giver("unstable_strike_nuke", () -> rod("nuke", "Orbital Strike: Nuke", "Rings of TNT fall from the sky"));
        giver("unstable_strike_stab", () -> rod("stab", "Orbital Strike: Stab", "A column of TNT drills down"));
        giver("unstable_strike_dogs", () -> rod("dogs", "Orbital Strike: Dogs", i("dogs") + " armoured wolves drop in"));
        giver("unstable_null_horn", () -> SmpItems.make(Material.GOAT_HORN, "unstable_null_horn", "Null Horn", Ui.mode("unstable"), "Use: summon Null to fight for you for 60s"));
        sub("unstable", (s, a) -> {
            String what = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
            switch (what) {
                case "trader" -> { Player p = Ui.player(s); hb.bots.spawn(p.getLocation(), Bot.Arch.TRADER, Bot.Tier.NORMAL, null, null, "Unstable Trader"); Ui.ok(s, "Trader spawned."); }
                case "null" -> { Player p = Ui.player(s); hb.bots.spawn(p.getLocation().add(p.getLocation().getDirection().multiply(4)), Bot.Arch.NULL, Bot.Tier.HARD, null, null, "Null"); Ui.ok(s, "Null spawned. It hunts everyone."); }
                case "worlds" -> Ui.info(s, "Broken worlds: " + WorldMods.BrokenWorlds.NAMES + (hb.modules.running("broken_worlds") ? " · /homebase worlds go <name>" : " · turn on World › Broken worlds first"));
                default -> Ui.info(s, "/homebase unstable trader · null · worlds   (strike rods: /homebase give unstable_strike_nuke|stab|dogs, unstable_null_horn)");
            }
        });
    }
    @Override protected void onStop() { for (Entity e : temp) if (e.isValid()) e.remove(); temp.clear(); }

    private ItemStack rod(String kind, String name, String lore) {
        return SmpItems.make(Material.FISHING_ROD, "unstable_strike:" + kind, name, Ui.mode("unstable"), lore, "Cast at a block up to 100 away. One use.");
    }

    @Override public String rules() {
        return "Unstable: orbital strike rods are one-use: cast at a block up to 100 blocks away. Nuke (cooldown " + i("nuke_cd") + "s), Stab (" + i("stab_cd")
            + "s) and Dogs (" + i("dogs_cd") + "s). The Null Horn summons Null to fight for you for 60 seconds (cooldown " + i("horn_cd") + "s). The Unstable Trader swaps strikes for nether stars and emeralds. Broken worlds may be open for exploring.";
    }
    @Override public List<String> state(Player p) {
        List<String> l = new ArrayList<>();
        for (String k : List.of("nuke", "stab", "dogs", "horn")) { long left = cooldownLeft(p, k); if (left > 0) l.add(k + " cooldown: " + left + "s"); }
        return l.isEmpty() ? List.of("Strikes: all ready") : l;
    }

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
        Block target = p.getTargetBlockExact(100);
        if (target == null) { p.sendActionBar(Component.text("No block in range (100)", Ui.WARN)); return; }
        long left = cooldown(p, kind, i(kind + "_cd"));
        if (left > 0) { p.sendActionBar(Component.text(kind + " ready in " + left + "s", Ui.GREY)); return; }
        SmpItems.consumeOne(p, rod);
        Location at = target.getLocation().add(0.5, 1, 0.5);
        switch (kind) {
            case "nuke" -> nuke(p, at);
            case "stab" -> stab(p, at);
            case "dogs" -> dogs(p, at);
            default -> {}
        }
        Bukkit.getServer().sendMessage(Component.text(p.getName() + " called an orbital " + kind + " strike!", Ui.mode("unstable")));
    }

    private TNTPrimed tnt(Location l, int fuse, Player source) {
        TNTPrimed t = l.getWorld().spawn(l, TNTPrimed.class, x -> { x.setFuseTicks(fuse); x.setSource(source); });
        t.setMetadata("homebase_strike", new FixedMetadataValue(hb, true));
        return t;
    }

    private void nuke(Player p, Location at) {
        int cap = i("nuke_tnt"), placed = 0;
        Location sky = at.clone();
        sky.setY(Math.min(at.getWorld().getMaxHeight() - 2, at.getY() + 80));
        for (int ring = 0; ring < 10 && placed < cap; ring++) {
            double radius = 1 + ring * 3;
            int count = Math.max(1, (int) (radius * 2.2));
            for (int k = 0; k < count && placed < cap; k++, placed++) {
                double ang = 2 * Math.PI * k / count;
                Location l = sky.clone().add(Math.cos(ang) * radius, 0, Math.sin(ang) * radius);
                int delay = ring * 2;
                later(1 + delay, () -> tnt(l, 100 + jitter(), p));
            }
        }
        at.getWorld().playSound(at, Sound.ENTITY_WITHER_SPAWN, 3, 0.5f);
    }
    private static int jitter() { return java.util.concurrent.ThreadLocalRandom.current().nextInt(20); }

    private void stab(Player p, Location at) {
        World w = at.getWorld();
        int bottom = w.getMinHeight() + 1, n = 0;
        for (int y = (int) at.getY(); y > bottom && n < 64; y -= 4, n++) {
            Location l = new Location(w, at.getX(), y, at.getZ());
            later(1 + n, () -> tnt(l, 10 + (int) Math.max(0, (at.getY() - l.getY()) / 6), p));
        }
        w.playSound(at, Sound.ITEM_TRIDENT_THUNDER, 3, 0.7f);
    }

    private void dogs(Player p, Location at) {
        int n = i("dogs");
        Player victim = null; double best = 400;
        for (Player o : at.getWorld().getPlayers()) if (!o.equals(p) && o.getGameMode() == GameMode.SURVIVAL) { double d = o.getLocation().distanceSquared(at); if (d < best) { best = d; victim = o; } }
        Player tgt = victim;
        for (int k = 0; k < n; k++) {
            Location l = at.clone().add(java.util.concurrent.ThreadLocalRandom.current().nextDouble(-4, 4), 20 + k % 5, java.util.concurrent.ThreadLocalRandom.current().nextDouble(-4, 4));
            later(1 + k / 5, () -> {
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

    @EventHandler
    public void horn(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) return;
        Player p = e.getPlayer();
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!"unstable_null_horn".equals(SmpItems.tag(it))) return;
        long left = cooldown(p, "horn", i("horn_cd"));
        if (left > 0) { e.setCancelled(true); p.sendActionBar(Component.text("Null Horn ready in " + left + "s", Ui.GREY)); return; }
        try {
            Bot b = hb.bots.spawn(p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(-2)), Bot.Arch.NULL, Bot.Tier.HARD, "null-" + p.getName(), p.getUniqueId(), "Null");
            b.follow = true;
            b.expiresAt = System.currentTimeMillis() + 60_000;
            p.sendMessage(Component.text("Null answers your call for 60 seconds.", Ui.mode("unstable")));
        } catch (IllegalStateException ex) { p.sendActionBar(Component.text("Null can't come right now", Ui.WARN)); }
    }

    /** Strike TNT respects the server's TNT rules for players but never chains into an unbounded number of primed TNT. */
    @EventHandler(ignoreCancelled = true)
    public void explode(EntityExplodeEvent e) {
        if (e.getEntity().hasMetadata("homebase_strike") && e.blockList().size() > 400) e.blockList().subList(400, e.blockList().size()).clear();
    }
}
