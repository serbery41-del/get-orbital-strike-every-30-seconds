package com.apexpvp.lobby;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Hotbar actions, inventory lock, launch pads, lobby void rescue and lobby building protection. */
public final class LobbyListener implements Listener {
    private final ApexPvP plugin;

    public LobbyListener(ApexPvP plugin) { this.plugin = plugin; }

    private boolean locked(ApexPlayer ap) {
        if (ap == null) return false;
        if (ap.buildMode) return false;
        return !ap.inMatch() && ap.state() != PlayerState.EDITING;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void use(PlayerInteractEvent e) {
        if (e.getAction() == Action.PHYSICAL) { pad(e); return; }
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        String action = plugin.lobby().action(e.getItem());
        if (action == null) return;
        Player p = e.getPlayer();
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null || ap.inMatch()) return;
        e.setCancelled(true);
        switch (action) {
            case LobbyManager.RANKED -> plugin.dialogs().queueCategories(p, true);
            case LobbyManager.CASUAL -> plugin.dialogs().queueCategories(p, false);
            case LobbyManager.SPECTATE -> plugin.dialogs().spectate(p);
            case LobbyManager.PRACTICE -> plugin.dialogs().practiceMenu(p);
            case LobbyManager.EDITOR -> plugin.dialogs().kitEditorSelect(p);
            case LobbyManager.PARTY -> plugin.dialogs().party(p);
            case LobbyManager.PROFILE -> plugin.dialogs().profile(p, ap.profile());
            case LobbyManager.SETTINGS -> plugin.dialogs().settings(p);
            case LobbyManager.LEAVE_QUEUE -> plugin.queues().leave(ap, true);
            case LobbyManager.LEAVE_SPECTATE -> plugin.matches().removeSpectator(ap, true);
            default -> {}
        }
    }

    private void pad(PlayerInteractEvent e) {
        if (!plugin.cfg().launchPadsEnabled) return;
        Block b = e.getClickedBlock();
        if (b == null || b.getType() != plugin.cfg().launchPlate) return;
        if (b.getRelative(BlockFace.DOWN).getType() != plugin.cfg().launchBase) return;
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap == null || ap.inMatch()) return;
        e.setCancelled(true);
        plugin.lobby().launch(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void click(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (!locked(ap)) return;
        if (e.getView().getTopInventory().getHolder() instanceof com.apexpvp.gui.ApexInventory) return;
        e.setCancelled(true);
        ItemStack cur = e.getCurrentItem();
        String action = plugin.lobby().action(cur);
        if (action != null && e.getClickedInventory() == p.getInventory()) {
            p.closeInventory();
            plugin.getServer().getScheduler().runTask(plugin, () -> p.performCommand(switch (action) {
                case LobbyManager.RANKED -> "queue ranked";
                case LobbyManager.CASUAL -> "queue casual";
                case LobbyManager.SPECTATE -> "spectate";
                case LobbyManager.PRACTICE -> "practice";
                case LobbyManager.EDITOR -> "kiteditor";
                case LobbyManager.PARTY -> "party";
                case LobbyManager.PROFILE -> "profile";
                case LobbyManager.SETTINGS -> "settings";
                case LobbyManager.LEAVE_QUEUE -> "queue leave";
                default -> "hub";
            }));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void drag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getView().getTopInventory().getHolder() instanceof com.apexpvp.gui.ApexInventory) return;
        if (locked(plugin.profiles().get(p.getUniqueId()))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void drop(PlayerDropItemEvent e) {
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (locked(ap) || plugin.lobby().action(e.getItemDrop().getItemStack()) != null) { e.setCancelled(true); return; }
        // Dropped items inside matches vanish instead of littering the arena (kits are reapplied every round).
        if (ap != null && ap.inMatch() && ap.match().kit.rules.build()) return;
        if (ap != null && ap.inMatch()) e.getItemDrop().setTicksLived(1);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void swap(PlayerSwapHandItemsEvent e) {
        if (locked(plugin.profiles().get(e.getPlayer().getUniqueId()))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void pickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && locked(plugin.profiles().get(p.getUniqueId()))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void place(BlockPlaceEvent e) {
        if (e.getBlock().getWorld() == plugin.arenas().world()) return;
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap != null && !ap.buildMode) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void breakBlock(BlockBreakEvent e) {
        if (e.getBlock().getWorld() == plugin.arenas().world()) return;
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap != null && !ap.buildMode) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void voidRescue(PlayerMoveEvent e) {
        Location to = e.getTo();
        if (to.getBlockY() == e.getFrom().getBlockY()) return;
        if (to.getWorld() == plugin.arenas().world()) return;
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap == null || ap.inMatch() || ap.spectating() != null) return;
        Location spawn = plugin.lobby().spawn();
        if (to.getWorld() == spawn.getWorld() && to.getY() < spawn.getY() - plugin.cfg().lobbyVoidDepth) {
            e.getPlayer().teleport(spawn);
            e.getPlayer().setFallDistance(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void gamemodeGuard(PlayerGameModeChangeEvent e) {
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap != null && ap.buildMode && e.getNewGameMode() != GameMode.CREATIVE) ap.buildMode = false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void hunger(PlayerItemDamageEvent e) {
        ApexPlayer ap = plugin.profiles().get(e.getPlayer().getUniqueId());
        if (ap != null && ap.inMatch()) return;
        if (e.getItem().getType() != Material.AIR) e.setCancelled(true);
    }
}
