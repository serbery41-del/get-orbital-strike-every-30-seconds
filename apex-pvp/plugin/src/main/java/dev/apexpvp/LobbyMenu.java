package dev.apexpvp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gamemode picker shown in the lobby (/apexpvp menu): one icon per gamemode.
 * Clicking delegates to {@link ApexPvPPlugin#playGamemode} (kit + arena build).
 */
public final class LobbyMenu implements InventoryHolder {

    private final Inventory inventory;
    private final Map<Integer, String> slotModes = new HashMap<>();

    public LobbyMenu(ApexPvPPlugin plugin) {
        this.inventory = Bukkit.createInventory(this, 45,
                Component.text("ApexPvP v2 - pick a gamemode", NamedColor.GOLD));
        int slot = 0;
        for (GameModes.Mode mode : plugin.gameModes().modesInOrder()) {
            if (slot >= 45) {
                break;
            }
            ItemStack icon = new ItemStack(iconFor(mode.id()));
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                meta.displayName(Component.text(mode.display(), NamedColor.GOLD));
                meta.lore(List.of(
                        Component.text("Map: " + mode.mapId(), NamedColor.GRAY),
                        Component.text("Totems: " + mode.totemCap() + " · Pearls: " + mode.pearlCap(), NamedColor.GRAY),
                        Component.text("Click to play", NamedColor.GREEN)));
                icon.setItemMeta(meta);
            }
            inventory.setItem(slot, icon);
            slotModes.put(slot, mode.id());
            slot++;
        }
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public String modeAt(int slot) {
        return slotModes.get(slot);
    }

    static Material iconFor(String modeId) {
        return switch (modeId) {
            case "crystal" -> Material.END_CRYSTAL;
            case "anchor" -> Material.RESPAWN_ANCHOR;
            case "bow" -> Material.BOW;
            case "crossbow" -> Material.CROSSBOW;
            case "shield" -> Material.SHIELD;
            case "mole" -> Material.DIAMOND_PICKAXE;
            case "elytra-mace" -> Material.ELYTRA;
            case "mace", "mace-only", "spear-mace" -> Material.MACE;
            case "spear" -> Material.NETHERITE_SPEAR;
            case "pot" -> Material.SPLASH_POTION;
            case "uhc" -> Material.GOLDEN_APPLE;
            case "ocean" -> Material.TRIDENT;
            case "sword" -> Material.DIAMOND_SWORD;
            case "axe" -> Material.DIAMOND_AXE;
            case "diasmp" -> Material.DIAMOND_CHESTPLATE;
            case "cart" -> Material.TNT_MINECART;
            case "flame" -> Material.FIRE_CHARGE;
            case "forest" -> Material.OAK_SAPLING;
            case "lifesteal" -> Material.GLISTERING_MELON_SLICE;
            case "commander" -> Material.BEACON;
            case "law-hq" -> Material.IRON_BARS;
            case "law-raid" -> Material.IRON_DOOR;
            case "mafia" -> Material.SPYGLASS;
            case "nethop" -> Material.NETHERRACK;
            case "null-army" -> Material.WITHER_SKELETON_SKULL;
            case "parrot-army" -> Material.FEATHER;
            case "prison-break" -> Material.CHAIN;
            case "moneysmp" -> Material.GOLD_BLOCK;
            case "smp" -> Material.GRASS_BLOCK;
            default -> Material.IRON_SWORD;
        };
    }
}

/** Routes lobby-menu clicks to {@link ApexPvPPlugin#playGamemode}. */
final class LobbyMenuListener implements Listener {

    private final ApexPvPPlugin plugin;

    LobbyMenuListener(ApexPvPPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof LobbyMenu menu)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        String modeId = menu.modeAt(event.getRawSlot());
        if (modeId == null) {
            return;
        }
        player.closeInventory();
        plugin.playGamemode(player, modeId);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof LobbyMenu) {
            event.setCancelled(true);
        }
    }
}
