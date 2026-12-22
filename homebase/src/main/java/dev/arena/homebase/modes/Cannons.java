package dev.arena.homebase.modes;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.bots.Bot;
import dev.arena.homebase.core.Ui;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.util.Vector;

/**
 * The other Unstable SMP cannons, as one-use rods: orbital pearl (summons your squad), wither, mob, arrow, orbital
 * arrow, ender pearl and wind charge. Everything spawned is capped and temporary so a shot can't lag the server.
 */
final class Cannons {
    record Info(String kind, String name, String lore) {}
    static final List<Info> ALL = List.of(
        new Info("pearl_orbital", "Orbital Pearl Cannon", "Stasis pearls drop your team and bots on the target"),
        new Info("wither", "Orbital Strike: Wither", "Blue wither skulls rain down"),
        new Info("mob", "Orbital Mob Cannon", "Wardens, creakings and brutes drop in"),
        new Info("arrow", "Arrow Cannon", "A fast volley straight where you look"),
        new Info("arrow_orbital", "Orbital Arrow Cannon", "Arrows pour down on the target"),
        new Info("enderpearl", "Ender Pearl Cannon", "Flings you far where you look"),
        new Info("wind", "Orbital Wind Charge Cannon", "Launches everyone at the target"));
    /** These fire along your view, so they don't need a block in range. */
    static final Set<String> AIMED = Set.of("arrow", "enderpearl");
    static final String PEARL = "homebase_cannon_pearl";

    private final HomebasePlugin hb;
    private final BiConsumer<Long, Runnable> later;
    private final List<Entity> temp;

    Cannons(HomebasePlugin hb, BiConsumer<Long, Runnable> later, List<Entity> temp) { this.hb = hb; this.later = later; this.temp = temp; }

    void fire(String kind, Player p, Location at) {
        switch (kind) {
            case "pearl_orbital" -> pearlOrbital(p, at);
            case "wither" -> wither(p, at);
            case "mob" -> mobs(p, at);
            case "arrow" -> arrows(p);
            case "arrow_orbital" -> arrowRain(p, at);
            case "enderpearl" -> enderPearl(p);
            case "wind" -> wind(p, at);
            default -> {}
        }
    }

    private <T extends Entity> T temporary(T e, int seconds) {
        e.setPersistent(false);
        temp.add(e);
        later.accept(20L * seconds, () -> { if (e.isValid()) e.remove(); temp.remove(e); });
        return e;
    }

    private static Location above(Location at, double height) {
        Location l = at.clone();
        l.setY(Math.min(at.getWorld().getMaxHeight() - 2, at.getY() + height));
        return l;
    }

    private void pearlOrbital(Player p, Location at) {
        for (int k = 0; k < 24; k++) {
            Location from = above(at, 25).add(rnd(5), rnd(3), rnd(5));
            later.accept(1L + k / 3, () -> temporary(from.getWorld().spawn(from, EnderPearl.class, e -> e.setVelocity(new Vector(0, -0.6, 0))), 10));
        }
        later.accept(30L, () -> {
            int n = 0;
            List<Player> squad = new ArrayList<>();
            if (p.isOnline()) squad.add(p);
            String team = hb.store.getString(hb.store.p(p.getUniqueId(), "team"));
            if (team != null) for (Player o : Bukkit.getOnlinePlayers())
                if (!o.equals(p) && team.equals(hb.store.getString(hb.store.p(o.getUniqueId(), "team")))) squad.add(o);
            for (String name : hb.vex.ownedBy(p.getUniqueId())) { Player b = Bukkit.getPlayerExact(name); if (b != null) squad.add(b); }
            for (Player o : squad) { o.teleport(spread(at, n++), PlayerTeleportEvent.TeleportCause.PLUGIN); o.setFallDistance(0); }
            for (Bot b : hb.bots.all())
                if (p.getUniqueId().equals(b.owner) && b.body.isValid()) { b.body.teleport(spread(at, n++)); b.walkTo = null; b.stay = false; }
            at.getWorld().playSound(at, Sound.ENTITY_ENDERMAN_TELEPORT, 2, 0.8f);
            at.getWorld().spawnParticle(Particle.PORTAL, at.clone().add(0, 1, 0), 120, 2, 1, 2, 0.8);
        });
    }

    private static Location spread(Location at, int n) { return at.clone().add((n % 5) - 2, 0, (n / 5) % 5 - 2); }

    private void wither(Player p, Location at) {
        at.getWorld().playSound(at, Sound.ENTITY_WITHER_SPAWN, 3, 0.8f);
        for (int k = 0; k < 24; k++) {
            double a = k * Math.PI / 4, r = 2 + 2 * (k / 8);
            Location from = above(at, 30).add(Math.cos(a) * r, 0, Math.sin(a) * r);
            later.accept(5L + k / 8 * 6L, () -> temporary(from.getWorld().spawn(from, WitherSkull.class, s -> {
                s.setCharged(true);
                s.setShooter(p);
                s.setVelocity(new Vector(0, -1.4, 0));
                s.setMetadata("homebase_strike", new FixedMetadataValue(hb, true));
            }), 15));
        }
    }

    private void mobs(Player p, Location at) {
        LivingEntity victim = victim(p, at);
        List<Class<? extends Mob>> types = List.of(Warden.class, Warden.class, Creaking.class, Creaking.class, Creaking.class, Creaking.class,
            PiglinBrute.class, PiglinBrute.class, PiglinBrute.class, PiglinBrute.class);
        for (int k = 0; k < types.size(); k++) {
            Class<? extends Mob> type = types.get(k);
            Location from = above(at, 4).add(rnd(4), 0, rnd(4));
            later.accept(1L + k * 2L, () -> {
                Mob m = temporary(from.getWorld().spawn(from, type, e -> {
                    if (e instanceof PiglinBrute brute) brute.setImmuneToZombification(true);
                }), 60);
                m.getWorld().spawnParticle(Particle.PORTAL, m.getLocation(), 30, 0.3, 0.6, 0.3, 0.5);
                if (victim != null && victim.isValid()) {
                    if (m instanceof Warden w) w.setAnger(victim, 150);
                    m.setTarget(victim);
                }
            });
        }
    }

    private static LivingEntity victim(Player p, Location at) {
        Player victim = null;
        double best = 400;
        for (Player o : at.getWorld().getPlayers())
            if (!o.equals(p) && o.getGameMode() == GameMode.SURVIVAL) {
                double d = o.getLocation().distanceSquared(at);
                if (d < best) { best = d; victim = o; }
            }
        return victim;
    }

    private void arrow(Player p, Location from, Vector velocity) {
        Arrow a = temporary(from.getWorld().spawn(from, Arrow.class, x -> {
            x.setShooter(p);
            x.setVelocity(velocity);
            x.setCritical(true);
            x.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        }), 8);
        a.setDamage(3);
    }

    private void arrows(Player p) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection();
        Location muzzle = eye.clone().add(dir.clone().multiply(2));
        p.getWorld().playSound(eye, Sound.ITEM_CROSSBOW_SHOOT, 2, 0.6f);
        for (int k = 0; k < 40; k++) {
            later.accept(1L + k / 4, () -> arrow(p, muzzle.clone().add(rnd(0.3), rnd(0.3), rnd(0.3)), dir.clone().multiply(5)));
        }
    }

    private void arrowRain(Player p, Location at) {
        for (int k = 0; k < 120; k++) {
            Location from = above(at, 30).add(rnd(4), rnd(2), rnd(4));
            later.accept(1L + k / 10, () -> arrow(p, from, new Vector(0, -3.5, 0)));
        }
    }

    /** The landing is handled by the mode's hit event, which teleports with a plugin cause, so pearl limits don't apply. */
    private void enderPearl(Player p) {
        Vector dir = p.getEyeLocation().getDirection();
        EnderPearl pearl = p.getWorld().spawn(p.getEyeLocation().add(dir), EnderPearl.class, e -> {
            e.setMetadata(PEARL, new FixedMetadataValue(hb, p.getUniqueId().toString()));
            e.setVelocity(dir.clone().multiply(4.5));
        });
        temporary(pearl, 30);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 1.4f);
    }

    private void wind(Player p, Location at) {
        for (int k = 0; k < 16; k++) {
            double a = k * Math.PI / 4, r = k < 8 ? 1.5 : 3.5;
            Location from = above(at, 12).add(Math.cos(a) * r, 0, Math.sin(a) * r);
            later.accept(1L + k / 4, () -> temporary(from.getWorld().spawn(from, WindCharge.class, w -> {
                w.setShooter(p);
                w.setVelocity(new Vector(0, -1.2, 0));
            }), 8));
        }
        at.getWorld().playSound(at, Sound.ENTITY_BREEZE_SHOOT, 2, 0.8f);
    }

    private static double rnd(double r) { return ThreadLocalRandom.current().nextDouble(-r, r); }
}
