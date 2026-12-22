package dev.arena.stasis;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.FluidLevelChangeEvent;
import org.bukkit.event.block.SpongeAbsorbEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.List;

/**
 * Records the original state of every block the game changes (so /stasis end can undo it),
 * protects the chambers, handles chamber buttons, deaths, respawns and rejoining players.
 * Recording listeners run at MONITOR with ignoreCancelled so only changes that really happen are journaled.
 */
public final class GameListener implements Listener {
    private final StasisPlugin plugin;

    GameListener(StasisPlugin plugin) {
        this.plugin = plugin;
    }

    private Game game() {
        return plugin.game();
    }

    // ------------------------------------------------------------ chamber buttons

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        Chamber chamber = game().chamberAtButton(event.getClickedBlock());
        if (chamber == null) return;
        // only react once (main hand), and never let the off-hand item get placed instead
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        if (event.getHand() != EquipmentSlot.HAND) {
            event.setCancelled(true);
            return;
        }
        event.setUseInteractedBlock(org.bukkit.event.Event.Result.ALLOW);
        Player presser = event.getPlayer();
        Game.PullResult result = game().pull(chamber, presser.getName());
        switch (result) {
            case PULLED -> presser.sendMessage(Game.msg(presser.getUniqueId().equals(chamber.owner)
                    ? "You pulled yourself to your own chamber." : "You pulled " + chamber.ownerName + " to this chamber!", net.kyori.adventure.text.format.NamedTextColor.LIGHT_PURPLE));
            case ALREADY_USED -> {
                presser.sendMessage(Game.msg(chamber.ownerName + "'s stasis was already used.", net.kyori.adventure.text.format.NamedTextColor.GRAY));
                presser.playSound(presser.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 1f, 1.2f);
            }
            case OWNER_OFFLINE -> presser.sendMessage(Game.msg(chamber.ownerName + " is offline - nothing happened.", net.kyori.adventure.text.format.NamedTextColor.GRAY));
            case OWNER_ELIMINATED -> presser.sendMessage(Game.msg(chamber.ownerName + " is already out.", net.kyori.adventure.text.format.NamedTextColor.GRAY));
            case OUTSIDE_BORDER -> presser.sendMessage(Game.msg(chamber.ownerName + "'s chamber is outside the border now - it no longer works.", net.kyori.adventure.text.format.NamedTextColor.RED));
            case NOT_ACTIVE -> { }
        }
    }

    // ------------------------------------------------------------ chamber protection + journal

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectBreak(BlockBreakEvent event) {
        if (game().isProtected(event.getBlock())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Game.msg("Stasis chambers can't be broken - press the button instead.", net.kyori.adventure.text.format.NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordBreak(BlockBreakEvent event) {
        game().record(event.getBlock());
        recordAttached(event.getBlock());
    }

    /** Blocks above (torches, flowers, doors...) pop off when their support is broken; remember them too. */
    private void recordAttached(Block b) {
        if (!game().recording(b.getWorld())) return;
        for (int dy = 1; dy <= 2; dy++) {
            Block up = b.getRelative(0, dy, 0);
            if (up.getType().isAir()) break;
            game().record(up);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectPlace(BlockPlaceEvent event) {
        if (game().isProtected(event.getBlockPlaced())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordPlace(BlockPlaceEvent event) {
        if (event instanceof BlockMultiPlaceEvent multi) {
            for (BlockState s : multi.getReplacedBlockStates()) game().record(s);
        } else {
            game().record(event.getBlockReplacedState());
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectBucket(PlayerBucketEmptyEvent event) {
        if (game().isProtected(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordBucket(PlayerBucketEmptyEvent event) {
        game().record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectFill(PlayerBucketFillEvent event) {
        if (game().isProtected(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordFill(PlayerBucketFillEvent event) {
        game().record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        explode(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (event.getExplodedBlockState() != null) game().record(event.getExplodedBlockState());
        explode(event.blockList());
    }

    private void explode(List<Block> blocks) {
        blocks.removeIf(game()::isProtected);
        for (Block b : blocks) {
            game().record(b);
            recordAttached(b);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectFlow(BlockFromToEvent event) {
        if (game().isProtected(event.getToBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordFlow(BlockFromToEvent event) {
        game().record(event.getToBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordFluidLevel(FluidLevelChangeEvent event) {
        game().record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectPistonExtend(BlockPistonExtendEvent event) {
        for (Block b : event.getBlocks()) {
            if (game().isProtected(b) || game().isProtected(b.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordPistonExtend(BlockPistonExtendEvent event) {
        game().record(event.getBlock());
        game().record(event.getBlock().getRelative(event.getDirection()));
        for (Block b : event.getBlocks()) {
            game().record(b);
            game().record(b.getRelative(event.getDirection()));
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectPistonRetract(BlockPistonRetractEvent event) {
        for (Block b : event.getBlocks()) {
            if (game().isProtected(b) || game().isProtected(b.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordPistonRetract(BlockPistonRetractEvent event) {
        game().record(event.getBlock());
        game().record(event.getBlock().getRelative(event.getDirection().getOppositeFace()));
        for (Block b : event.getBlocks()) {
            game().record(b);
            game().record(b.getRelative(event.getDirection()));
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectEntityChange(EntityChangeBlockEvent event) {
        if (game().isProtected(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordEntityChange(EntityChangeBlockEvent event) {
        game().record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectBurn(BlockBurnEvent event) {
        if (game().isProtected(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordBurn(BlockBurnEvent event) {
        game().record(event.getBlock());
        recordAttached(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordIgnite(BlockIgniteEvent event) {
        game().record(event.getBlock());
    }

    /** Only fire spreading matters; grass/mycelium/vines spreading naturally does not need undoing. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordSpread(BlockSpreadEvent event) {
        Material type = event.getNewState().getType();
        if (type == Material.FIRE || type == Material.SOUL_FIRE) game().record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectForm(BlockFormEvent event) {
        if (game().isProtected(event.getBlock())) event.setCancelled(true);
    }

    /** Lava + water products. Snow and ice forming from weather is natural and not recorded. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordForm(BlockFormEvent event) {
        Material type = event.getNewState().getType();
        if (type == Material.COBBLESTONE || type == Material.STONE || type == Material.OBSIDIAN || type == Material.BASALT)
            game().record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectFade(BlockFadeEvent event) {
        if (game().isProtected(event.getBlock())) event.setCancelled(true);
    }

    /** Fire burning out (other fading, like ice melting, is natural). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordFade(BlockFadeEvent event) {
        Material type = event.getBlock().getType();
        if (type == Material.FIRE || type == Material.SOUL_FIRE) game().record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectDestroy(BlockDestroyEvent event) {
        if (game().isProtected(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordDestroy(BlockDestroyEvent event) {
        game().record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordTnt(TNTPrimeEvent event) {
        game().record(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordSponge(SpongeAbsorbEvent event) {
        game().record(event.getBlock());
        for (BlockState s : event.getBlocks()) game().record(s.getBlock());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void protectStructure(StructureGrowEvent event) {
        event.getBlocks().removeIf(s -> game().isProtected(s.getBlock()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordStructure(StructureGrowEvent event) {
        game().record(event.getLocation().getBlock());
        for (BlockState s : event.getBlocks()) game().record(s.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordFertilize(BlockFertilizeEvent event) {
        game().record(event.getBlock());
        for (BlockState s : event.getBlocks()) game().record(s.getBlock());
    }

    // ------------------------------------------------------------ players

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        game().onDeath(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        Player p = event.getPlayer();
        Location at = game().respawnLocation(p);
        if (at == null) return;
        event.setRespawnLocation(at);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) game().afterRespawn(p);
        }, 1L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        game().onJoin(event.getPlayer());
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity e : event.getEntities()) if (game().isStaleDisplay(e)) e.remove();
    }
}
