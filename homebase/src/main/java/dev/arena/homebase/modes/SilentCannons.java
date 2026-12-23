package dev.arena.homebase.modes;

import dev.arena.homebase.core.Platform;
import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.common.Silent;
import java.util.*;
import java.util.function.BiConsumer;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.entity.*;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * The anvil, sulfur cube and TNT minecart cannons. None of them plays a sound, shows particles or sends a message: the anvils
 * are silent and never become blocks, and the cubes end in a hand-made blast (damage, knockback and block removal)
 * instead of a vanilla explosion. Sulfur cubes don't exist in 1.21.11, so these are lookalikes built from displays.
 */
public final class SilentCannons {
    private final HomebasePlugin hb;
    private final BiConsumer<Long, Runnable> later;
    private final List<Entity> temp;

    public SilentCannons(HomebasePlugin hb, BiConsumer<Long, Runnable> later, List<Entity> temp) { this.hb = hb; this.later = later; this.temp = temp; }

    /** Returns the falling anvils. */
    public List<FallingBlock> anvil(Location at) {
        World w = at.getWorld();
        List<FallingBlock> out = new ArrayList<>();
        for (double[] o : Silent.anvils()) {
            Location from = new Location(w, at.getX() + o[0], Math.min(Platform.maxY(w) - 2, at.getY() + Silent.ANVIL_HEIGHT + o[1]), at.getZ() + o[2]);
            if (!from.getBlock().getType().isAir()) continue;
            FallingBlock f = Platform.spawn(from, FallingBlock.class, b -> {
                b.setBlockData(Material.ANVIL.createBlockData());
                b.setSilent(true);
                b.setDropItem(false);
                b.setCancelDrop(true);
                b.setHurtEntities(true);
                b.setDamagePerBlock(Silent.ANVIL_DAMAGE_PER_BLOCK);
                b.setMaxDamage(Silent.ANVIL_MAX_DAMAGE);
                b.setPersistent(false);
            });
            out.add(f);
            temp.add(f);
            later.accept(200L, () -> { f.remove(); temp.remove(f); });
        }
        return out;
    }

    /** 25 TNT minecarts fired straight down. Each ends in the silent blast, never in its own loud explosion. */
    public List<ExplosiveMinecart> minecarts(Player shooter, Location at) {
        World w = at.getWorld();
        List<ExplosiveMinecart> out = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            Location from = new Location(w, at.getX() + (i % 5 - 2) * 1.5, Math.min(Platform.maxY(w) - 2, at.getY() + 25 + i % 4 * 2), at.getZ() + (i / 5 - 2) * 1.5);
            if (!from.getBlock().isPassable()) continue;
            ExplosiveMinecart cart = Platform.spawn(from, ExplosiveMinecart.class, m -> {
                m.setSilent(true);
                m.setPersistent(false);
                m.setVelocity(new Vector(0, -0.8, 0));
            });
            out.add(cart);
            temp.add(cart);
            later.accept(1L, () -> fall(cart, shooter, at.getY(), 0, from.getY()));
        }
        return out;
    }

    private void fall(ExplosiveMinecart cart, Player shooter, double targetY, int age, double lastY) {
        if (!cart.isValid()) { temp.remove(cart); return; }
        Location here = cart.getLocation();
        // Vanilla would blow the cart up after a 3 block fall, so the fall is forgotten every tick.
        cart.setFallDistance(0);
        // Also ends at the target's height, so a cart never drops on through a hole an earlier one made.
        boolean landed = here.getY() <= targetY + 0.5 || cart.isOnGround() || age > 2 && lastY - here.getY() < 0.05 || age > 200;
        if (landed) {
            blast(shooter, cart, here.add(0, 0.5, 0));
            cart.remove();
            temp.remove(cart);
            return;
        }
        later.accept(1L, () -> fall(cart, shooter, targetY, age + 1, here.getY()));
    }

    private record Live(Silent.Cube cube, BlockDisplay shell, BlockDisplay core) {}

    public void sulfur(Player shooter, Location at) {
        World w = at.getWorld();
        double top = Math.min(Platform.maxY(w) - 2, at.getY() + 12);
        for (int i = 0; i < Silent.CUBES; i++) {
            Silent.Cube c = Silent.Cube.of(i, at.getX(), top + i % 3, at.getZ());
            Location from = new Location(w, c.x, c.y, c.z);
            Live live = new Live(c, display(from, Material.YELLOW_STAINED_GLASS, 1f), display(from, Material.TNT, 0.6f));
            // Fuses end two ticks apart, so nine blasts never edit blocks in the same tick.
            int fuse = Silent.FUSE + i * 2;
            later.accept(1L, () -> step(live, shooter, fuse));
        }
    }

    private BlockDisplay display(Location at, Material m, float size) {
        BlockDisplay d = Platform.spawn(at, BlockDisplay.class, b -> {
            b.setBlock(m.createBlockData());
            b.setTransformation(new Transformation(new Vector3f(-size / 2, (1 - size) / 2, -size / 2), new AxisAngle4f(), new Vector3f(size, size, size), new AxisAngle4f()));
            b.setTeleportDuration(1);
            b.setPersistent(false);
        });
        temp.add(d);
        return d;
    }

    private void step(Live l, Player shooter, int fuse) {
        if (!l.shell.isValid()) { discard(l); return; }
        World w = l.shell.getWorld();
        Silent.Cube c = l.cube;
        if (c.age >= fuse) {
            Location centre = new Location(w, c.x, c.y + 0.5, c.z);
            blast(shooter, l.shell, centre);
            discard(l);
            return;
        }
        c.step((x, y, z) -> w.getBlockAt((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)).isSolid());
        Location to = new Location(w, c.x, c.y, c.z);
        l.shell.teleport(to);
        l.core.teleport(to);
        later.accept(1L, () -> step(l, shooter, fuse));
    }

    private void discard(Live l) {
        l.shell.remove(); l.core.remove();
        temp.remove(l.shell); temp.remove(l.core);
    }

    private void blast(Player shooter, Entity cube, Location centre) {
        World w = centre.getWorld();
        double r = Silent.BLAST_RADIUS + 1;
        if (hb.crowd != null) {
            hb.crowd.blast(w, centre.getX(), centre.getY(), centre.getZ(), r, shooter == null ? null : shooter.getName());
        }
        for (Entity e : w.getNearbyEntities(centre, r, r, r)) {
            if (!(e instanceof LivingEntity le) || le.isInvulnerable()) continue;
            if (e instanceof Player p && (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR)) continue;
            Location body = le.getLocation().add(0, le.getHeight() / 2, 0);
            float damage = Silent.damage(body.distance(centre));
            if (damage <= 0) continue;
            le.setNoDamageTicks(0);
            if (shooter != null && shooter.isOnline()) le.damage(damage, shooter); else le.damage(damage);
            Vector push = body.toVector().subtract(centre.toVector());
            if (push.lengthSquared() > 1e-6 && le.isValid()) le.setVelocity(le.getVelocity().add(push.normalize().multiply(0.6).setY(0.45)));
        }
        List<Block> blocks = new ArrayList<>();
        for (int[] o : Silent.ball()) {
            int y = centre.getBlockY() + o[1];
            if (y < w.getMinHeight() || y >= Platform.maxY(w)) continue;
            Block b = w.getBlockAt(centre.getBlockX() + o[0], y, centre.getBlockZ() + o[2]);
            Material m = b.getType();
            if (m.isAir() || b.isLiquid() || dev.arena.homebase.core.Platform.blastResistance(m) >= 9 || b.getState(false) instanceof TileState) continue;
            blocks.add(b);
        }
        // Protection plugins can veto block damage exactly as they would for TNT.
        EntityExplodeEvent event = new EntityExplodeEvent(cube, centre, blocks, 0f, ExplosionResult.DESTROY);
        if (event.callEvent()) for (Block b : event.blockList()) b.setType(Material.AIR, false);
    }
}
