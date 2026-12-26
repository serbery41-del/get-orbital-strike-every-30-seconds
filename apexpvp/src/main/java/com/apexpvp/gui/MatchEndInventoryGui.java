package com.apexpvp.gui;

import com.apexpvp.ApexPvP;
import com.apexpvp.config.Messages;
import com.apexpvp.kit.Kit;
import com.apexpvp.match.InventorySnapshot;
import com.apexpvp.match.Participant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/** Read-only view of a fighter's final inventory, health, effects and match stats (/inv, "View Inventories"). */
public final class MatchEndInventoryGui implements ApexInventory {
    private static final int NEXT = 53, PREV = 45, CLOSE = 49;
    private final ApexPvP plugin;
    private final List<InventorySnapshot> all;
    private final int index;
    private final Inventory inv;

    private MatchEndInventoryGui(ApexPvP plugin, List<InventorySnapshot> all, int index) {
        this.plugin = plugin;
        this.all = all;
        this.index = index;
        InventorySnapshot s = all.get(index);
        this.inv = Bukkit.createInventory(this, 54, plugin.messages().get("inventory.title", Messages.p("player", s.ownerName())));
        draw(s);
    }

    public static void open(ApexPvP plugin, Player viewer, List<InventorySnapshot> snapshots, int index) {
        if (snapshots.isEmpty()) { plugin.messages().send(viewer, "inventory.none"); return; }
        viewer.openInventory(new MatchEndInventoryGui(plugin, new ArrayList<>(snapshots), Math.floorMod(index, snapshots.size())).inv);
    }

    @Override public Inventory getInventory() { return inv; }

    private void draw(InventorySnapshot s) {
        ItemStack[] c = s.contents();
        for (int i = 9; i < 36; i++) inv.setItem(i - 9, copy(c, i));
        for (int i = 0; i < 9; i++) inv.setItem(27 + i, copy(c, i));
        inv.setItem(36, copy(c, Kit.HELMET));
        inv.setItem(37, copy(c, Kit.CHEST));
        inv.setItem(38, copy(c, Kit.LEGS));
        inv.setItem(39, copy(c, Kit.BOOTS));
        inv.setItem(40, copy(c, Kit.OFFHAND));
        inv.setItem(42, GuiItems.button(Material.GLISTERING_MELON_SLICE, "<red>❤ " + String.format(Locale.ROOT, "%.1f", s.health() / 2.0) + " hearts"));
        inv.setItem(43, GuiItems.button(Material.COOKED_BEEF, "<gold>Food " + s.food() + "/20"));
        List<String> fx = new ArrayList<>();
        if (s.effects().isEmpty()) fx.add("<dark_gray>none");
        for (String e : s.effects()) fx.add("<gray>" + e);
        inv.setItem(44, GuiItems.button(Material.POTION, "<light_purple>Effects", fx.toArray(String[]::new)));
        int potions = 0;
        for (ItemStack it : c) if (it != null && (it.getType() == Material.SPLASH_POTION || it.getType() == Material.POTION)) potions += it.getAmount();
        Participant st = s.stats();
        int acc = st.potAccuracy();
        ItemStack stats = GuiItems.button(Material.PAPER, "<yellow>Match stats",
            "<gray>Hits: <white>" + st.hits + " <dark_gray>· <gray>Best combo: <white>" + st.maxCombo,
            "<gray>Damage dealt: <white>" + String.format(Locale.ROOT, "%.1f", st.damageDealt / 2.0) + "❤",
            "<gray>Damage taken: <white>" + String.format(Locale.ROOT, "%.1f", st.damageTaken / 2.0) + "❤",
            "<gray>Kills: <white>" + st.kills + " <dark_gray>· <gray>Deaths: <white>" + st.deaths,
            "<gray>Potions left: <white>" + potions + " <dark_gray>· <gray>Accuracy: <white>" + (acc < 0 ? "-" : acc + "%"),
            "<gray>Pearls: <white>" + st.pearls + " <dark_gray>· <gray>Gapples: <white>" + st.gapples,
            "<gray>Totems popped: <white>" + st.totems + " <dark_gray>· <gray>Crystals: <white>" + st.crystals);
        inv.setItem(41, stats);
        ItemStack filler = GuiItems.filler();
        for (int i = 45; i < 54; i++) inv.setItem(i, filler);
        ItemStack head = ItemStack.of(Material.PLAYER_HEAD);
        head.editMeta(SkullMeta.class, m -> {
            m.setOwningPlayer(Bukkit.getOfflinePlayer(s.owner()));
            m.displayName(GuiItems.noItalic(Messages.mm("<white>" + s.ownerName())));
            m.lore(List.of(GuiItems.noItalic(Messages.mm("<gray>" + s.kitName()))));
        });
        inv.setItem(CLOSE - 1, head);
        inv.setItem(CLOSE, GuiItems.button(Material.BARRIER, "<red>Close"));
        if (all.size() > 1) {
            InventorySnapshot prev = all.get(Math.floorMod(index - 1, all.size())), next = all.get((index + 1) % all.size());
            inv.setItem(PREV, GuiItems.button(Material.ARROW, "<yellow>← " + prev.ownerName()));
            inv.setItem(NEXT, GuiItems.button(Material.ARROW, "<yellow>" + next.ownerName() + " →"));
        }
    }

    private static ItemStack copy(ItemStack[] c, int i) { return i < c.length && c[i] != null ? c[i].clone() : null; }

    @Override
    public void click(InventoryClickEvent e) {
        e.setCancelled(true);
        if (e.getClickedInventory() != inv) return;
        Player p = (Player) e.getWhoClicked();
        int slot = e.getRawSlot();
        if (slot == CLOSE) p.closeInventory();
        else if (slot == NEXT && all.size() > 1) open(plugin, p, all, index + 1);
        else if (slot == PREV && all.size() > 1) open(plugin, p, all, index - 1);
    }
}
