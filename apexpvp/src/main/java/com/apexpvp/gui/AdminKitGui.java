package com.apexpvp.gui;

import com.apexpvp.ApexPvP;
import com.apexpvp.config.Messages;
import com.apexpvp.kit.Kit;
import java.io.IOException;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Admin kit editor (/apexpvp kit admin <id>): a free-form 41-slot view of a kit (36 storage + 4 armour + offhand)
 * that the admin can change arbitrarily — swap items in/out, change enchantments, anything. Saving writes a
 * server-wide kit override (kit-overrides.yml) so every player gets the new kit. Closing without saving returns
 * every item that came from the admin's own inventory.
 */
public final class AdminKitGui implements ApexInventory {
    public static final int SAVE = 45, INFO = 47, CLOSE = 49, BUTTON_ROW = 41;

    private final ApexPvP plugin;
    private final Kit kit;
    private final Inventory inv;
    private boolean saved;

    public AdminKitGui(ApexPvP plugin, Kit kit) {
        this.plugin = plugin;
        this.kit = kit;
        this.inv = Bukkit.createInventory(this, 54, Component.text("Admin kit editor: " + kit.id));
    }

    @Override public Inventory getInventory() { return inv; }

    public static void open(ApexPvP plugin, Player p, Kit kit) {
        AdminKitGui gui = new AdminKitGui(plugin, kit);
        ItemStack[] c = kit.contents();
        for (int i = 0; i < 36; i++) gui.inv.setItem(i, c[i]);
        gui.inv.setItem(36, c[Kit.BOOTS]);
        gui.inv.setItem(37, c[Kit.LEGS]);
        gui.inv.setItem(38, c[Kit.CHEST]);
        gui.inv.setItem(39, c[Kit.HELMET]);
        gui.inv.setItem(40, c[Kit.OFFHAND]);
        ItemStack filler = GuiItems.filler();
        for (int i = BUTTON_ROW; i < 54; i++) gui.inv.setItem(i, filler);
        gui.inv.setItem(SAVE, GuiItems.button(Material.LIME_CONCRETE, "<green><bold>Save kit for everyone",
            "<gray>Stores this layout as the server-wide override for <white>" + kit.id + "</white>.",
            "<gray>Applies immediately and survives restarts."));
        gui.inv.setItem(INFO, GuiItems.button(Material.KNOWLEDGE_BOOK, "<yellow>Kit: <white>" + kit.id,
            "<gray>Slots 0-35 storage, 36-39 armour (boots to helmet), 40 offhand.",
            "<gray>Drag or click items from your own inventory to swap them in."));
        gui.inv.setItem(CLOSE, GuiItems.button(Material.BARRIER, "<red>Close without saving",
            "<gray>Items you put in come back to your inventory."));
        p.openInventory(gui.inv);
    }

    private ItemStack[] capture() {
        ItemStack[] c = new ItemStack[Kit.SIZE];
        for (int i = 0; i < 36; i++) c[i] = clean(inv.getItem(i));
        c[Kit.BOOTS] = clean(inv.getItem(36));
        c[Kit.LEGS] = clean(inv.getItem(37));
        c[Kit.CHEST] = clean(inv.getItem(38));
        c[Kit.HELMET] = clean(inv.getItem(39));
        c[Kit.OFFHAND] = clean(inv.getItem(40));
        return c;
    }

    private static ItemStack clean(ItemStack it) {
        return it == null || it.isEmpty() ? null : it.clone();
    }

    private void save(Player p) {
        try {
            plugin.kits().saveOverride(kit.id, capture());
        } catch (IOException e) {
            p.sendMessage(Messages.mm(plugin.messages().raw("prefix") + "<red>Could not save kit " + kit.id + ": " + e.getMessage()));
            return;
        }
        saved = true;
        p.sendMessage(Messages.mm(plugin.messages().raw("prefix") + "<green>Kit <white>" + kit.id + "</white> saved for everyone."));
        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.2f);
        p.closeInventory();
    }

    @Override
    public void click(InventoryClickEvent e) {
        Player p = (Player) e.getWhoClicked();
        if (e.getClick() == ClickType.DOUBLE_CLICK || e.getAction() == InventoryAction.COLLECT_TO_CURSOR) { e.setCancelled(true); return; }
        if (e.getClickedInventory() != inv) return; // the admin's own inventory stays fully usable
        int slot = e.getRawSlot();
        if (slot == SAVE) { e.setCancelled(true); save(p); return; }
        if (slot == CLOSE) { e.setCancelled(true); p.closeInventory(); return; }
        if (slot >= BUTTON_ROW) e.setCancelled(true); // filler row is locked; slots 0-40 are free-form
    }

    @Override
    public void drag(InventoryDragEvent e) {
        for (int raw : e.getRawSlots()) {
            if (raw < inv.getSize() && raw >= BUTTON_ROW) { e.setCancelled(true); return; }
        }
    }

    @Override
    public void close(InventoryCloseEvent e) {
        if (saved) return;
        Player p = (Player) e.getPlayer();
        for (int i = 0; i < BUTTON_ROW; i++) {
            ItemStack it = inv.getItem(i);
            if (it != null && !it.isEmpty()) { inv.setItem(i, null); giveBack(p, it); }
        }
        ItemStack cursor = p.getItemOnCursor();
        if (cursor != null && !cursor.isEmpty()) { p.setItemOnCursor(null); giveBack(p, cursor); }
    }

    private void giveBack(Player p, ItemStack it) {
        var leftover = p.getInventory().addItem(it.clone());
        for (ItemStack left : leftover.values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
    }
}
