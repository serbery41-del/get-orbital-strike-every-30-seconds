package com.apexpvp.combat;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.config.ApexConfig;
import com.apexpvp.match.Match;
import com.apexpvp.match.MatchState;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Fast Crystal (spec section 5). A crystal that is hit — or swung at within reach — explodes and disappears in the same
 * tick, credited to the attacker. A processed-UUID set guarantees one explosion per crystal even when the swing and
 * the attack packet arrive together. Optional instant placement on obsidian/bedrock and phantom clean-up.
 */
public final class FastCrystalListener implements Listener {
    private static final float CRYSTAL_POWER = 6.0f;
    private final ApexPvP plugin;
    private final Set<UUID> processed = new HashSet<>();
    private final ArrayDeque<UUID> processedOrder = new ArrayDeque<>();

    public FastCrystalListener(ApexPvP plugin) { this.plugin = plugin; }

    private boolean enabledFor(Player p) {
        ApexConfig c = plugin.cfg();
        if (!c.fastCrystalEnabled) return false;
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null) return false;
        if (c.fastCrystalToggleable && !ap.settings().fastCrystal) return false;
        if (ap.inMatch()) {
            Match m = ap.match();
            return m.state == MatchState.FIGHTING && ap.participant().alive && m.kit.rules.fastCrystal();
        }
        return false;
    }

    private boolean markProcessed(UUID id) {
        if (!processed.add(id)) return false;
        processedOrder.addLast(id);
        while (processedOrder.size() > 512) processed.remove(processedOrder.removeFirst());
        return true;
    }

    /** Explodes a crystal now. Returns false if it was already handled. */
    private boolean detonate(EnderCrystal crystal, Player by) {
        if (crystal.isDead() || !crystal.isValid()) return false;
        if (crystal.getTicksLived() < plugin.cfg().minBreakTicks) return false;
        if (!markProcessed(crystal.getUniqueId())) return false;
        Location loc = crystal.getLocation();
        World w = crystal.getWorld();
        ApexPlayer ap = plugin.profiles().get(by.getUniqueId());
        boolean breakBlocks = ap != null && ap.inMatch() && ap.match().kit.rules.blockExplosions();
        plugin.combat().own(crystal, by);
        crystal.remove();
        w.createExplosion(by, loc, CRYSTAL_POWER, false, breakBlocks, false);
        if (ap != null && ap.inMatch()) ap.participant().crystals++;
        if (plugin.cfg().clearPhantomCrystals) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (Entity e : w.getNearbyEntities(loc, 0.75, 0.75, 0.75, x -> x instanceof EnderCrystal)) {
                    if (processed.contains(e.getUniqueId()) || e.getLocation().distanceSquared(loc) < 0.01) e.remove();
                }
            });
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof EnderCrystal crystal) || !(e.getDamager() instanceof Player p)) return;
        if (processed.contains(crystal.getUniqueId())) { e.setCancelled(true); return; }
        if (!enabledFor(p)) return;
        if (crystal.getTicksLived() < plugin.cfg().minBreakTicks) { e.setCancelled(true); return; }
        e.setCancelled(true);
        detonate(crystal, p);
    }

    /** Swing at a crystal the server can see but the attack packet missed (entity id desync). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent e) {
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        Player p = e.getPlayer();
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null || !ap.inMatch()) return;
        // A swing caused by placing/using an item is not an attack.
        if (Bukkit.getCurrentTick() - ap.lastRightClickTick <= 1) return;
        if (!enabledFor(p)) return;
        AttributeInstance reachAttr = p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        double reach = (reachAttr == null ? 3.0 : reachAttr.getValue()) + 0.25;
        Location eye = p.getEyeLocation();
        // Cheap prefilter: most swings have no crystal in reach at all - skip both ray traces then.
        if (p.getWorld().getNearbyEntities(eye, reach, reach, reach, x -> x instanceof EnderCrystal).isEmpty()) return;
        Vector dir = eye.getDirection();
        RayTraceResult hit = p.getWorld().rayTraceEntities(eye, dir, reach, 0.0, x -> x instanceof EnderCrystal);
        if (hit == null || !(hit.getHitEntity() instanceof EnderCrystal crystal)) return;
        RayTraceResult wall = p.getWorld().rayTraceBlocks(eye, dir, eye.toVector().distance(hit.getHitPosition()), FluidCollisionMode.NEVER, false);
        if (wall != null && wall.getHitBlock() != null) return;
        detonate(crystal, p);
    }

    /** Instant crystal placement on obsidian/bedrock, even on blocks placed this same tick. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onPlace(PlayerInteractEvent e) {
        if (!plugin.cfg().instantObsidianPlace || e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = e.getItem();
        if (item == null || item.getType() != Material.END_CRYSTAL) return;
        Block base = e.getClickedBlock();
        if (base == null || (base.getType() != Material.OBSIDIAN && base.getType() != Material.BEDROCK)) return;
        Player p = e.getPlayer();
        if (!enabledFor(p)) return;
        Block above = base.getRelative(BlockFace.UP);
        if (!above.getType().isAir()) return;
        BoundingBox space = new BoundingBox(base.getX(), base.getY() + 1, base.getZ(), base.getX() + 1, base.getY() + 3, base.getZ() + 1);
        if (!base.getWorld().getNearbyEntities(space, x -> !(x instanceof Player pl && pl.getGameMode() == GameMode.SPECTATOR)).isEmpty()) return;
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null || !ap.inMatch() || !ap.match().arena.contains(base.getX(), base.getY() + 1, base.getZ())) return;
        e.setCancelled(true);
        Location at = base.getLocation().add(0.5, 1.0, 0.5);
        EnderCrystal crystal = base.getWorld().spawn(at, EnderCrystal.class, c -> c.setShowingBottom(false));
        plugin.combat().own(crystal, p);
        if (p.getGameMode() != GameMode.CREATIVE) item.setAmount(item.getAmount() - 1);
        p.swingHand(e.getHand() == null ? EquipmentSlot.HAND : e.getHand());
    }

    public void clear() {
        processed.clear();
        processedOrder.clear();
    }
}
