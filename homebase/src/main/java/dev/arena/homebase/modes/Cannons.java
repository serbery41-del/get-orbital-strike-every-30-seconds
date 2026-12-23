package dev.arena.homebase.modes;

import dev.arena.homebase.core.Platform;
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
        new Info("wind", "Orbital Wind Charge Cannon", "Launches everyone at the target"),
        new Info("anvil", "Orbital Anvil Cannon", "49 silent anvils fall on the target"),
        new Info("sulfur", "Sulfur Cube Cannon", "Bouncing TNT-filled cubes, silent blast"),
        new Info("minecart", "Orbital TNT Minecart Cannon", "25 TNT minecarts shot down on the target"));
    /** These make no sound, no particles and no message at all. */
    static final Set<String> SILENT = Set.of("anvil", "sulfur", "minecart");
    /** These fire along your view, so they don't need a block in range. */
    static final Set<String> AIMED = Set.of("arrow", "enderpearl");
    static final String PEARL = "homebase_cannon_pearl", ARROW = "homebase_cannon_arrow";
    static final float SKULL_POWER = 20f;

    private final HomebasePlugin hb;
    private final BiConsumer<Long, Runnable> later;
    private final List<Entity> temp;

    private final SilentCannons silent;

    Cannons(HomebasePlugin hb, BiConsumer<Long, Runnable> later, List<Entity> temp) {
        this.hb = hb; this.later = later; this.temp = temp;
        silent = new SilentCannons(hb, later, temp);
    }

    void fire(String kind, Player p, Location at) {
        switch (kind) {
            case "pearl_orbital" -> pearlOrbital(p, at);
            case "wither" -> wither(p, at);
            case "mob" -> mobs(p, at);
            case "arrow" -> arrows(p);
            case "arrow_orbital" -> arrowRain(p, at);
            case "enderpearl" -> enderPearl(p);
            case "wind" -> wind(p, at);
            case "anvil" -> silent.anvil(at);
            case "sulfur" -> silent.sulfur(p, at);
            case "minecart" -> silent.minecarts(p, at);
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
        l.setY(Math.min(Platform.maxY(at.getWorld()) - 2, at.getY() + height));
        return l;
    }

    private void pearlOrbital(Player p, Location at) {
        for (int k = 0; k < 24; k++) {
            Location from = above(at, 25).add(rnd(5), rnd(3), rnd(5));
            later.accept(1L + k / 3, () -> temporary(Platform.spawn(from, EnderPearl.class, e -> e.setVelocity(new Vector(0, -0.6, 0))), 10));
        }
        later.accept(30L, () -> {
            int n = 0;
            List<Player> squad = new ArrayList<>();
            String team = hb.store.getString(hb.store.p(p.getUniqueId(), "team"));
            if (team != null) for (Player o : Bukkit.getOnlinePlayers())
                if (!o.equals(p) && team.equals(hb.store.getString(hb.store.p(o.getUniqueId(), "team")))) squad.add(o);
            for (String name : hb.vex.ownedBy(p.getUniqueId())) {
                Player b = Bukkit.getPlayerExact(name);
                if (b != null) { squad.add(b); hb.vex.release(name); } // stay and fight at the target; the horn calls them back
            }
            List<Bot> own = new ArrayList<>();
            for (Bot b : hb.bots.all()) if (p.getUniqueId().equals(b.owner) && b.body.isValid()) own.add(b);
            if (squad.isEmpty() && own.isEmpty() && p.isOnline()) squad.add(p); // nobody to send: go yourself
            if (at.getWorld() == null) return;
            for (Player o : squad) {
                if (!o.isOnline() || o.isDead()) continue;
                o.teleport(spread(at, n++), PlayerTeleportEvent.TeleportCause.PLUGIN);
                o.setFallDistance(0);
            }
            for (Bot b : own) {
                if (!b.body.isValid()) continue;
                b.body.teleport(spread(at, n++));
                b.walkTo = null; b.follow = false; b.guard = false; b.stay = false;
            }
            at.getWorld().spawnParticle(Particle.PORTAL, at.clone().add(0, 1, 0), 120, 2, 1, 2, 0.8);
        });
    }

    private static Location spread(Location at, int n) { return at.clone().add((n % 5) - 2, 0, (n / 5) % 5 - 2); }

    /**
     * Spoke's Wither Cannon: 240 silent charged blue wither skulls in 6 dense sweeping concentric waves
     * with dark soul-fire & squid-ink sky trails. Inner core drills straight through bases while angled
     * outer rings obliterate everything within ~28 blocks.
     */
    private void wither(Player p, Location at) {
        World w = at.getWorld();
        if (w == null) return;
        for (int k = 0; k < 240; k++) {
            int wave = k / 40;
            int idx = k % 40;
            double a = idx * (Math.PI * 2.0 / 40.0) + wave * 0.14;
            double ring = wave == 0 ? 1.5 : (idx % 2 == 0 ? 1.0 : 0.62) * (4.0 + wave * 4.8);
            Location from = above(at, 46 + wave * 3).add(Math.cos(a) * ring, 0, Math.sin(a) * ring);
            // Slight inward convergence on outer rings so skulls sweep dramatically across the target zone.
            Vector vel = new Vector(-Math.cos(a) * (wave == 0 ? 0.0 : 0.22), -2.4, -Math.sin(a) * (wave == 0 ? 0.0 : 0.22));
            later.accept(3L + wave * 6L, () -> {
                if (from.getWorld() == null) return;
                WitherSkull sk = temporary(Platform.spawn(from, WitherSkull.class, s -> {
                    s.setCharged(true);
                    s.setSilent(true);
                    s.setShooter(p);
                    s.setVelocity(vel);
                    s.setMetadata("homebase_strike", new FixedMetadataValue(hb, true));
                }), 15);
                from.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, from, 4, 0.25, 0.4, 0.25, 0.02);
                from.getWorld().spawnParticle(Particle.SQUID_INK, from, 2, 0.2, 0.2, 0.2, 0.01);
                // Periodic trailing particles along the skull's descent (no sound).
                for (long t = 2; t <= 16; t += 2) {
                    later.accept(t, () -> {
                        if (sk.isValid()) {
                            Location l = sk.getLocation();
                            l.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, l, 2, 0.12, 0.12, 0.12, 0.01);
                            l.getWorld().spawnParticle(Particle.SQUID_INK, l, 1, 0.08, 0.08, 0.08, 0.0);
                        }
                    });
                }
            });
        }
    }

    private void mobs(Player p, Location at) {
        LivingEntity victim = victim(p, at);
        List<Class<? extends Mob>> types = List.of(
            Warden.class, Warden.class, Warden.class, Warden.class,
            Creaking.class, Creaking.class, Creaking.class, Creaking.class, Creaking.class, Creaking.class, Creaking.class, Creaking.class,
            PiglinBrute.class, PiglinBrute.class, PiglinBrute.class, PiglinBrute.class, PiglinBrute.class,
            PiglinBrute.class, PiglinBrute.class, PiglinBrute.class, PiglinBrute.class, PiglinBrute.class);
        for (int k = 0; k < types.size(); k++) {
            Class<? extends Mob> type = types.get(k);
            Location from = above(at, 4).add(rnd(6), 0, rnd(6));
            later.accept(1L + k, () -> {
                Mob m = temporary(Platform.spawn(from, (Class<Mob>) type, e -> {
                    e.setSilent(true);
                    if (e instanceof PiglinBrute brute) brute.setImmuneToZombification(true);
                    e.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.STRENGTH, 20 * 60, 3, false, false));
                    e.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SPEED, 20 * 60, 1, false, false));
                    e.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.RESISTANCE, 20 * 60, 1, false, false));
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
        Arrow a = temporary(Platform.spawn(from, Arrow.class, x -> {
            x.setShooter(p);
            x.setSilent(true);
            x.setVelocity(velocity);
            x.setCritical(true);
            x.setPierceLevel(5);
            x.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            x.setMetadata(ARROW, new FixedMetadataValue(hb, true));
        }), 8);
        a.setDamage(2.5);
    }

    /** 200 piercing arrows in one second, aimed where you look when each burst leaves. */
    private void arrows(Player p) {
        for (int burst = 0; burst < 20; burst++) {
            later.accept(1L + burst, () -> {
                if (!p.isOnline()) return;
                Location eye = p.getEyeLocation();
                Vector dir = eye.getDirection();
                Location muzzle = eye.clone().add(dir.clone().multiply(1.5));
                for (int k = 0; k < 10; k++)
                    arrow(p, muzzle.clone().add(rnd(0.25), rnd(0.25), rnd(0.25)), dir.clone().multiply(6).add(new Vector(rnd(0.12), rnd(0.12), rnd(0.12))));
            });
        }
    }

    private void arrowRain(Player p, Location at) {
        for (int k = 0; k < 360; k++) {
            Location from = above(at, 30).add(rnd(5), rnd(2), rnd(5));
            later.accept(1L + k / 18, () -> arrow(p, from, new Vector(0, -4, 0)));
        }
    }

    /** The landing is handled by the mode's hit event, which teleports with a plugin cause, so pearl limits don't apply. */
    private void enderPearl(Player p) {
        Vector dir = p.getEyeLocation().getDirection();
        EnderPearl pearl = Platform.spawn(p.getEyeLocation().add(dir), EnderPearl.class, e -> {
            e.setSilent(true);
            e.setMetadata(PEARL, new FixedMetadataValue(hb, p.getUniqueId().toString()));
            e.setVelocity(dir.clone().multiply(10.0));
        });
        temporary(pearl, 30);
    }

    private void wind(Player p, Location at) {
        // 10x stronger: 160 silent wind charges in sweeping concentric rings + huge upward shockwave impulse.
        for (int k = 0; k < 160; k++) {
            int ring = k / 32;
            double a = (k % 32) * (Math.PI * 2.0 / 32.0) + ring * 0.1;
            double r = 1.2 + ring * 1.8;
            Location from = above(at, 12 + ring * 2).add(Math.cos(a) * r, 0, Math.sin(a) * r);
            later.accept(1L + ring * 2L, () -> temporary(Platform.spawn(from, WindCharge.class, w -> {
                w.setSilent(true);
                w.setShooter(p);
                w.setVelocity(new Vector(0, -2.2, 0));
            }), 8));
        }
        if (at.getWorld() != null) {
            later.accept(6L, () -> {
                for (Entity en : at.getWorld().getNearbyEntities(at, 12, 8, 12)) {
                    if (!(en instanceof LivingEntity le) || en.equals(p)) continue;
                    Vector away = le.getLocation().toVector().subtract(at.toVector()).setY(0);
                    if (away.lengthSquared() < 1e-4) away = new Vector(1, 0, 0);
                    le.setVelocity(away.normalize().multiply(3.0).setY(2.0));
                }
            });
        }
    }

    private static double rnd(double r) { return ThreadLocalRandom.current().nextDouble(-r, r); }
}
