package dev.arena.homebase.core;

import dev.arena.homebase.HomebasePlugin;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitTask;

/**
 * Union of every active ban (feature bans + SMP mode bans). Most restrictive wins: an item banned by anything is banned.
 * The enforcement listener only exists while at least one item is banned.
 */
public final class Bans implements Listener {
    /** Implemented by modules and modes that ban items. Value = player-facing reason. */
    public interface Source { Map<Material, String> bans(); }

    private final HomebasePlugin hb;
    private final Map<Material, List<String>> banned = new EnumMap<>(Material.class);
    private boolean listening;
    private BukkitTask sweep;

    public Bans(HomebasePlugin hb) { this.hb = hb; }

    public Map<Material, List<String>> view() { return Collections.unmodifiableMap(banned); }
    public boolean banned(Material m) { return banned.containsKey(m); }

    public void refresh(Collection<?> modules) {
        banned.clear();
        for (Object o : modules) if (o instanceof Source s) s.bans().forEach((m, why) -> banned.computeIfAbsent(m, k -> new ArrayList<>()).add(why));
        if (!banned.isEmpty() && !listening) {
            Bukkit.getPluginManager().registerEvents(this, hb);
            sweep = Bukkit.getScheduler().runTaskTimer(hb, this::sweepAll, 100L, 100L);
            listening = true;
        } else if (banned.isEmpty() && listening) {
            HandlerList.unregisterAll(this);
            if (sweep != null) sweep.cancel();
            listening = false;
        }
    }

    private boolean bad(ItemStack i) { return i != null && banned.containsKey(i.getType()); }
    private boolean exempt(HumanEntity p) { return p.hasPermission("homebase.exempt"); }
    private void tell(Player p, Material m) { p.sendActionBar(Component.text(pretty(m) + " is banned on this server", Ui.BAD)); }
    public static String pretty(Material m) {
        String s = m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    @EventHandler(ignoreCancelled = false, priority = EventPriority.LOW)
    public void interact(PlayerInteractEvent e) {
        if (e.getAction() == Action.PHYSICAL || exempt(e.getPlayer())) return;
        if (bad(e.getItem())) { e.setCancelled(true); tell(e.getPlayer(), e.getItem().getType()); }
    }
    @EventHandler(ignoreCancelled = true)
    public void interactEntity(PlayerInteractEntityEvent e) {
        ItemStack i = e.getPlayer().getInventory().getItem(e.getHand());
        if (!exempt(e.getPlayer()) && bad(i)) { e.setCancelled(true); tell(e.getPlayer(), i.getType()); }
    }
    @EventHandler(ignoreCancelled = true)
    public void consume(PlayerItemConsumeEvent e) { if (!exempt(e.getPlayer()) && bad(e.getItem())) { e.setCancelled(true); tell(e.getPlayer(), e.getItem().getType()); } }
    @EventHandler
    public void prepare(PrepareItemCraftEvent e) { if (bad(e.getInventory().getResult()) && !e.getViewers().stream().allMatch(this::exempt)) e.getInventory().setResult(null); }
    @EventHandler(ignoreCancelled = true)
    public void craft(CraftItemEvent e) { if (bad(e.getRecipe().getResult()) && !exempt(e.getWhoClicked())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true)
    public void pickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && !exempt(p) && bad(e.getItem().getItemStack())) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true)
    public void glide(EntityToggleGlideEvent e) {
        if (e.isGliding() && banned.containsKey(Material.ELYTRA) && e.getEntity() instanceof Player p && !exempt(p)) e.setCancelled(true);
    }
    @EventHandler public void join(PlayerJoinEvent e) { sweep(e.getPlayer()); }
    @EventHandler public void held(PlayerItemHeldEvent e) { ItemStack i = e.getPlayer().getInventory().getItem(e.getNewSlot()); if (bad(i) && !exempt(e.getPlayer())) tell(e.getPlayer(), i.getType()); }

    private void sweepAll() { for (Player p : Bukkit.getOnlinePlayers()) sweep(p); }

    /** Removes banned items from inventory and armour. They are deleted, not dropped, so they can't be passed on. */
    private void sweep(Player p) {
        if (exempt(p)) return;
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        boolean changed = false;
        Material seen = null;
        for (int n = 0; n < contents.length; n++) if (bad(contents[n])) { seen = contents[n].getType(); contents[n] = null; changed = true; }
        if (changed) { inv.setContents(contents); p.sendMessage(Component.text("Removed banned item: " + pretty(seen), Ui.BAD)); }
    }
}
