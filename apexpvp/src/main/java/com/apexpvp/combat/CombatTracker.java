package com.apexpvp.combat;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.entity.*;

/**
 * Who is responsible for indirect damage: crystals and TNT minecarts placed or broken by a player, primed TNT, and
 * respawn anchors detonated outside the Nether (spec section 5). Entries expire after a few seconds.
 */
public final class CombatTracker {
    private record Owner(UUID player, long at) {}
    private record AnchorMark(UUID world, double x, double y, double z, UUID player, long at) {}

    private static final long ENTITY_TTL = 60_000, ANCHOR_TTL = 1_500;
    private final Map<UUID, Owner> entityOwners = new HashMap<>();
    private final ArrayDeque<AnchorMark> anchors = new ArrayDeque<>();

    public void own(Entity e, Player p) { entityOwners.put(e.getUniqueId(), new Owner(p.getUniqueId(), System.currentTimeMillis())); }

    public void anchor(Location l, Player p) {
        anchors.addLast(new AnchorMark(l.getWorld().getUID(), l.getX() + 0.5, l.getY() + 0.5, l.getZ() + 0.5, p.getUniqueId(), System.currentTimeMillis()));
        while (anchors.size() > 64) anchors.removeFirst();
    }

    /** Resolves the player behind a damaging entity, or null. */
    public UUID responsible(Entity damager) {
        if (damager == null) return null;
        if (damager instanceof Player p) return p.getUniqueId();
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) return p.getUniqueId();
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) return p.getUniqueId();
        if (damager instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player p) return p.getUniqueId();
        if (damager instanceof Tameable t && t.getOwner() instanceof Player p) return p.getUniqueId();
        Owner o = entityOwners.get(damager.getUniqueId());
        if (o != null && System.currentTimeMillis() - o.at < ENTITY_TTL) return o.player;
        return null;
    }

    /** Nearest anchor detonation within 10 blocks in the last 1.5 s. */
    public UUID anchorNear(Location l) {
        long now = System.currentTimeMillis();
        UUID best = null;
        double bestD = 100;
        UUID w = l.getWorld().getUID();
        for (AnchorMark a : anchors) {
            if (now - a.at > ANCHOR_TTL || !a.world.equals(w)) continue;
            double dx = a.x - l.getX(), dy = a.y - l.getY(), dz = a.z - l.getZ();
            double d = dx * dx + dy * dy + dz * dz;
            if (d < bestD) { bestD = d; best = a.player; }
        }
        return best;
    }

    public void purge() {
        long now = System.currentTimeMillis();
        entityOwners.values().removeIf(o -> now - o.at > ENTITY_TTL);
        while (!anchors.isEmpty() && now - anchors.peekFirst().at > ANCHOR_TTL) anchors.removeFirst();
    }

    public void forgetPlayer(UUID player) {
        entityOwners.values().removeIf(o -> o.player.equals(player));
    }

    public void clear() {
        entityOwners.clear();
        anchors.clear();
    }
}
