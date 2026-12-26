package com.apexpvp.gui;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import com.apexpvp.config.Messages;
import com.apexpvp.kit.Kit;
import com.apexpvp.kit.KitLayoutService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * Kit editor (spec section 7). The player's own 36 inventory slots hold the layout; the chest above has the offhand slot
 * and the Save / Reset / Preset buttons. Saving validates against the kit's item manifest so nothing can be duplicated
 * or smuggled in. Presets: click to load, shift-click to save the current arrangement into it.
 */
public final class KitEditorGui implements ApexInventory {
    public static final int OFFHAND_SLOT = 4, SAVE = 10, RESET = 12, PRESET_1 = 14, CANCEL = 22, INFO = 18;

    private final ApexPvP plugin;
    private final Kit kit;
    private final Inventory inv;
    private boolean saved;

    public KitEditorGui(ApexPvP plugin, Kit kit) {
        this.plugin = plugin;
        this.kit = kit;
        this.inv = Bukkit.createInventory(this, 27, plugin.messages().get("editor.title", Messages.mini("kitname", kit.displayName)));
    }

    @Override public Inventory getInventory() { return inv; }

    public Kit kit() { return kit; }

    /** Opens the editor and loads the current layout into the player's inventory. */
    public static void open(ApexPvP plugin, Player p, ApexPlayer ap, Kit kit) {
        if (ap.inMatch() || ap.state() == PlayerState.QUEUED) { plugin.messages().send(p, "editor.busy"); return; }
        if (ap.spectating() != null) plugin.matches().removeSpectator(ap, false);
        KitEditorGui gui = new KitEditorGui(plugin, kit);
        ap.state(PlayerState.EDITING);
        ap.editingKit(kit.id);
        ap.sidebarDirty = true;
        gui.load(p, plugin.layouts().active(ap, kit));
        gui.drawButtons(ap);
        p.openInventory(gui.inv);
        plugin.messages().send(p, "editor.opened", Messages.mini("kitname", kit.displayName));
    }

    private void load(Player p, ItemStack[] layout37) {
        PlayerInventory pi = p.getInventory();
        pi.clear();
        ItemStack[] storage = new ItemStack[36];
        System.arraycopy(layout37, 0, storage, 0, 36);
        pi.setStorageContents(storage);
        inv.setItem(OFFHAND_SLOT, layout37[36]);
    }

    private void drawButtons(ApexPlayer ap) {
        ItemStack filler = GuiItems.filler();
        for (int i = 0; i < inv.getSize(); i++) if (i != OFFHAND_SLOT) inv.setItem(i, filler);
        inv.setItem(3, GuiItems.button(Material.SHIELD, "<gray>Offhand <dark_gray>→"));
        inv.setItem(5, GuiItems.button(Material.SHIELD, "<dark_gray>← <gray>Offhand"));
        inv.setItem(SAVE, GuiItems.button(Material.LIME_CONCRETE, "<green><bold>Save layout", "<gray>Uses this arrangement every round."));
        inv.setItem(RESET, GuiItems.button(Material.ORANGE_CONCRETE, "<gold><bold>Reset to default", "<gray>Restores the kit's original layout."));
        for (int i = 0; i < KitLayoutService.PRESETS; i++) {
            boolean has = plugin.layouts().hasPreset(ap, kit, i + 1);
            inv.setItem(PRESET_1 + i, GuiItems.button(has ? Material.WRITABLE_BOOK : Material.BOOK, "<aqua>Preset " + (i + 1) + (has ? "" : " <dark_gray>(empty)"),
                "<gray>Click: <white>load", "<gray>Shift-click: <white>save current layout here"));
        }
        inv.setItem(INFO, GuiItems.button(Material.KNOWLEDGE_BOOK, "<yellow>How to edit",
            "<gray>Rearrange items in your inventory below.", "<gray>Put the offhand item in the top slot.", "<gray>Armour is fixed by the kit."));
        inv.setItem(CANCEL, GuiItems.button(Material.BARRIER, "<red>Close without saving"));
    }

    private ItemStack[] collect(Player p) {
        ItemStack[] l = new ItemStack[37];
        ItemStack[] storage = p.getInventory().getStorageContents();
        for (int i = 0; i < 36; i++) l[i] = storage[i] == null || storage[i].isEmpty() ? null : storage[i].clone();
        ItemStack off = inv.getItem(OFFHAND_SLOT);
        l[36] = off == null || off.isEmpty() ? null : off.clone();
        ItemStack cursor = p.getItemOnCursor();
        if (!cursor.isEmpty()) {
            // An item still held on the cursor goes into the first free slot so validation sees it.
            for (int i = 0; i < 36; i++) if (l[i] == null) { l[i] = cursor.clone(); break; }
        }
        return l;
    }

    @Override
    public void click(InventoryClickEvent e) {
        Player p = (Player) e.getWhoClicked();
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null) { e.setCancelled(true); return; }
        Inventory clicked = e.getClickedInventory();
        if (e.getClick() == ClickType.DOUBLE_CLICK || e.getAction() == InventoryAction.COLLECT_TO_CURSOR) { e.setCancelled(true); return; }
        if (clicked == null) { e.setCancelled(true); return; }
        if (clicked == p.getInventory()) {
            // Moving within the player's 36 slots is allowed; armour slots and shift-moves into buttons are not.
            if (e.getSlotType() == InventoryType.SlotType.ARMOR) { e.setCancelled(true); return; }
            if (e.isShiftClick()) { e.setCancelled(true); return; }
            if (e.getClick() == ClickType.DROP || e.getClick() == ClickType.CONTROL_DROP) e.setCancelled(true);
            return;
        }
        int slot = e.getRawSlot();
        if (slot == OFFHAND_SLOT) {
            if (e.isShiftClick() || e.getClick() == ClickType.NUMBER_KEY || e.getClick() == ClickType.DROP || e.getClick() == ClickType.CONTROL_DROP) e.setCancelled(true);
            return;
        }
        e.setCancelled(true);
        if (slot == SAVE) save(p, ap, 0);
        else if (slot == RESET) {
            plugin.layouts().reset(ap, kit);
            load(p, kit.layoutDefault());
            p.setItemOnCursor(null);
            plugin.messages().send(p, "editor.reset");
            sound(p, ap, Sound.BLOCK_ANVIL_USE);
        } else if (slot >= PRESET_1 && slot < PRESET_1 + KitLayoutService.PRESETS) {
            int preset = slot - PRESET_1 + 1;
            if (e.isShiftClick()) {
                save(p, ap, preset);
            } else {
                ItemStack[] l = plugin.layouts().stored(ap, kit, preset);
                if (l == null) { plugin.messages().send(p, "editor.preset-empty", Messages.p("preset", preset)); return; }
                p.setItemOnCursor(null);
                load(p, l);
                plugin.messages().send(p, "editor.preset-loaded", Messages.p("preset", preset));
                sound(p, ap, Sound.ITEM_BOOK_PAGE_TURN);
            }
        } else if (slot == CANCEL) {
            p.closeInventory();
        }
    }

    private void save(Player p, ApexPlayer ap, int preset) {
        String problem = plugin.layouts().save(ap, kit, preset, collect(p));
        if (problem != null) {
            plugin.messages().send(p, "editor.invalid", Messages.p("reason", problem));
            sound(p, ap, Sound.ENTITY_VILLAGER_NO);
            return;
        }
        if (preset == 0) saved = true;
        plugin.messages().send(p, preset == 0 ? "editor.saved" : "editor.preset-saved", Messages.p("preset", preset), Messages.mini("kitname", kit.displayName));
        sound(p, ap, Sound.ENTITY_PLAYER_LEVELUP);
        if (preset == 0 && ap.practiceEditKit != null) {
            // Came from the Practice menu: closing returns there with the kit/difficulty still preselected.
            p.closeInventory();
            return;
        }
        drawButtons(ap);
    }

    private static void sound(Player p, ApexPlayer ap, Sound s) {
        if (ap.settings().sounds) p.playSound(p.getLocation(), s, 0.7f, 1.2f);
    }

    @Override
    public void drag(InventoryDragEvent e) {
        for (int raw : e.getRawSlots()) {
            if (raw < inv.getSize() && raw != OFFHAND_SLOT) { e.setCancelled(true); return; }
        }
    }

    @Override
    public void close(InventoryCloseEvent e) {
        Player p = (Player) e.getPlayer();
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (ap == null || !p.isOnline() || ap.state() != PlayerState.EDITING) return;
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof KitEditorGui) return;
            plugin.editor().finish(p, ap, saved);
        });
    }
}
