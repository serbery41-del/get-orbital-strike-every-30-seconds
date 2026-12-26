package com.apexpvp.arena;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.match.Match;
import com.apexpvp.match.MatchState;
import java.util.Iterator;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.StructureGrowEvent;

/**
 * Snapshot-before-first-change for every block in an active arena (spec section 10), build rules per kit, and a frozen
 * arena world when no match is running. Lookups are O(1) via packed grid slots; no allocation unless a block is
 * captured for the first time.
 */
public final class ArenaListener implements Listener {
    private final ApexPvP plugin;

    public ArenaListener(ApexPvP plugin) { this.plugin = plugin; }

    private World arenaWorld() { return plugin.arenas().world(); }

    /** Match fighting in the arena that contains the block, or null. Cancels the event if the block is in the arena world but not changeable. */
    private Match live(Block b, Cancellable e) {
        if (b.getWorld() != arenaWorld()) return null;
        Arena a = plugin.arenas().at(b.getWorld(), b.getX(), b.getY(), b.getZ());
        Match m = a == null ? null : a.match();
        if (m == null || m.state != MatchState.FIGHTING) {
            if (plugin.practice().canBuildIn(b)) return null; // practice arena: let it change, nothing to snapshot
            e.setCancelled(true);
            return null;
        }
        return m;
    }

    private void capture(Match m, Block b) { m.snapshot.record(b); }

    // ---------------------------------------------------------------- player edits

    private Match buildMatch(Player p, Block b, Cancellable e) {
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap != null && ap.buildMode && p.hasPermission("apexpvp.admin")) return null;
        if (b.getWorld() != arenaWorld()) return null;
        // Practice sessions have no Match/snapshot: allow building inside the practice arena, nothing to capture.
        if (ap != null && plugin.practice().canBuild(p.getUniqueId(), b)) return null;
        if (ap == null || !ap.inMatch() || ap.match().state != MatchState.FIGHTING || !ap.participant().alive) { e.setCancelled(true); return null; }
        Match m = ap.match();
        Arena a = m.arena;
        if (!m.kit.rules.build() || !a.contains(b.getX(), b.getY(), b.getZ()) || b.getY() > a.maxY(m.kit.rules.maxBuildHeight())) {
            e.setCancelled(true);
            return null;
        }
        return m;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void place(BlockPlaceEvent e) {
        if (e instanceof BlockMultiPlaceEvent) return;
        Match m = buildMatch(e.getPlayer(), e.getBlockPlaced(), e);
        if (m == null) return;
        Block b = e.getBlockPlaced();
        m.snapshot.record(b.getX(), b.getY(), b.getZ(), e.getBlockReplacedState().getBlockData());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void multiPlace(BlockMultiPlaceEvent e) {
        Match m = buildMatch(e.getPlayer(), e.getBlockPlaced(), e);
        if (m == null) return;
        for (BlockState s : e.getReplacedBlockStates()) m.snapshot.record(s.getX(), s.getY(), s.getZ(), s.getBlockData());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void breakBlock(BlockBreakEvent e) {
        Match m = buildMatch(e.getPlayer(), e.getBlock(), e);
        if (m == null) return;
        capture(m, e.getBlock());
        e.setDropItems(false);
        e.setExpToDrop(0);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void bucketEmpty(PlayerBucketEmptyEvent e) {
        Match m = buildMatch(e.getPlayer(), e.getBlock(), e);
        if (m != null) capture(m, e.getBlock());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void bucketFill(PlayerBucketFillEvent e) {
        Match m = buildMatch(e.getPlayer(), e.getBlockClicked(), e);
        if (m != null) capture(m, e.getBlockClicked());
    }

    /** Doors, trapdoors, levers, anchors, cake… change state on right click. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void interact(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || b.getWorld() != arenaWorld()) return;
        if (e.getAction() == org.bukkit.event.block.Action.PHYSICAL || b.getType().isInteractable()) {
            Arena a = plugin.arenas().at(b.getWorld(), b.getX(), b.getY(), b.getZ());
            Match m = a == null ? null : a.match();
            if (m != null && m.state == MatchState.FIGHTING) capture(m, b);
            else if (e.getAction() == org.bukkit.event.block.Action.PHYSICAL) e.setCancelled(true);
        }
    }

    // ---------------------------------------------------------------- world-driven changes

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void entityExplode(EntityExplodeEvent e) {
        if (e.getLocation().getWorld() != arenaWorld()) return;
        Arena a = plugin.arenas().at(e.getLocation().getWorld(), e.getLocation().getBlockX(), e.getLocation().getBlockY(), e.getLocation().getBlockZ());
        Match m = a == null ? null : a.match();
        filterExplosion(m, e.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void blockExplode(BlockExplodeEvent e) {
        Block b = e.getBlock();
        if (b.getWorld() != arenaWorld()) return;
        Arena a = plugin.arenas().at(b.getWorld(), b.getX(), b.getY(), b.getZ());
        Match m = a == null ? null : a.match();
        if (m != null) {
            BlockState before = e.getExplodedBlockState();
            if (before != null) m.snapshot.record(before.getX(), before.getY(), before.getZ(), before.getBlockData());
        }
        filterExplosion(m, e.blockList());
    }

    private void filterExplosion(Match m, List<Block> blocks) {
        if (m == null || m.state != MatchState.FIGHTING || !m.kit.rules.blockExplosions()) { blocks.clear(); return; }
        for (Iterator<Block> it = blocks.iterator(); it.hasNext(); ) {
            Block b = it.next();
            if (!m.arena.contains(b.getX(), b.getY(), b.getZ())) { it.remove(); continue; }
            capture(m, b);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void flow(BlockFromToEvent e) {
        Block to = e.getToBlock();
        if (to.getWorld() != arenaWorld()) return;
        Match m = live(to, e);
        if (m == null) return;
        if (!m.arena.contains(to.getX(), to.getY(), to.getZ())) { e.setCancelled(true); return; }
        capture(m, to);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void form(BlockFormEvent e) { Match m = live(e.getBlock(), e); if (m != null) capture(m, e.getBlock()); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void spread(BlockSpreadEvent e) { Match m = live(e.getBlock(), e); if (m != null) capture(m, e.getBlock()); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void fade(BlockFadeEvent e) { Match m = live(e.getBlock(), e); if (m != null) capture(m, e.getBlock()); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void burn(BlockBurnEvent e) { Match m = live(e.getBlock(), e); if (m != null) capture(m, e.getBlock()); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void ignite(BlockIgniteEvent e) { Match m = live(e.getBlock(), e); if (m != null) capture(m, e.getBlock()); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void decay(LeavesDecayEvent e) { if (e.getBlock().getWorld() == arenaWorld()) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void grow(BlockGrowEvent e) { Match m = live(e.getBlock(), e); if (m != null) capture(m, e.getBlock()); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void tnt(TNTPrimeEvent e) { Match m = live(e.getBlock(), e); if (m != null) capture(m, e.getBlock()); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void changeBlock(EntityChangeBlockEvent e) { Match m = live(e.getBlock(), e); if (m != null) capture(m, e.getBlock()); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void piston(BlockPistonExtendEvent e) {
        Match m = live(e.getBlock(), e);
        if (m == null) return;
        capture(m, e.getBlock());
        for (Block b : e.getBlocks()) { capture(m, b); capture(m, b.getRelative(e.getDirection())); }
        capture(m, e.getBlock().getRelative(e.getDirection()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void piston(BlockPistonRetractEvent e) {
        Match m = live(e.getBlock(), e);
        if (m == null) return;
        capture(m, e.getBlock());
        capture(m, e.getBlock().getRelative(e.getDirection().getOppositeFace()));
        for (Block b : e.getBlocks()) { capture(m, b); capture(m, b.getRelative(e.getDirection())); }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void sponge(SpongeAbsorbEvent e) {
        Match m = live(e.getBlock(), e);
        if (m == null) return;
        capture(m, e.getBlock());
        for (BlockState s : e.getBlocks()) m.snapshot.record(s.getX(), s.getY(), s.getZ(), s.getBlock().getBlockData());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void fertilize(BlockFertilizeEvent e) {
        Match m = live(e.getBlock(), e);
        if (m == null) return;
        for (BlockState s : e.getBlocks()) m.snapshot.record(s.getX(), s.getY(), s.getZ(), s.getBlock().getBlockData());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void structure(StructureGrowEvent e) {
        if (e.getWorld() != arenaWorld()) return;
        Block root = e.getLocation().getBlock();
        Match m = live(root, e);
        if (m == null) return;
        for (BlockState s : e.getBlocks()) m.snapshot.record(s.getX(), s.getY(), s.getZ(), s.getBlock().getBlockData());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void dispense(BlockDispenseEvent e) {
        if (e.getBlock().getWorld() != arenaWorld()) return;
        Match m = live(e.getBlock(), e);
        if (m == null) return;
        Material t = e.getItem().getType();
        if (t == Material.WATER_BUCKET || t == Material.LAVA_BUCKET || t == Material.BUCKET || t == Material.FLINT_AND_STEEL || t == Material.POWDER_SNOW_BUCKET) {
            org.bukkit.block.data.BlockData d = e.getBlock().getBlockData();
            if (d instanceof org.bukkit.block.data.Directional dir) capture(m, e.getBlock().getRelative(dir.getFacing()));
        }
    }
}
