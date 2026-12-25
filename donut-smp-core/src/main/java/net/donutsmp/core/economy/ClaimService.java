package net.donutsmp.core.economy;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Claim Vault: items that could not go straight into an inventory (full inventory on purchase,
 * order deliveries to offline creators, expired listings, duel overflow, crash recovery) wait here
 * until the owner withdraws them with /claim. Items are stored as serialized stacks.
 */
public final class ClaimService {
    public record Entry(long id, String source, ItemStack item, long createdAt) {}

    private final DonutSMPCore plugin;

    public ClaimService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    /** Blocking insert; call from async threads. */
    public void add(UUID owner, String source, ItemStack item) {
        if (item == null || item.getType() == Material.AIR || item.getAmount() <= 0) return;
        try {
            plugin.db().tx(c -> {
                add(c, owner, source, item);
                return null;
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("claim add failed: " + e.getMessage());
        }
    }

    /** Insert inside an existing transaction (vault delivery stays atomic with the calling update). */
    public void add(java.sql.Connection c, UUID owner, String source, ItemStack item) throws SQLException {
        if (item == null || item.getType() == Material.AIR || item.getAmount() <= 0) return;
        try (PreparedStatement ps = c.prepareStatement(
            "INSERT INTO claim_vault (owner_uuid, source_type, item_base64, amount, created_at) VALUES (?, ?, ?, ?, ?)")) {
            ps.setString(1, owner.toString());
            ps.setString(2, source);
            ps.setString(3, encode(item));
            ps.setLong(4, item.getAmount());
            ps.setLong(5, System.currentTimeMillis());
            ps.executeUpdate();
        }
    }

    public void addAsync(UUID owner, String source, ItemStack item) {
        ItemStack copy = item == null ? null : item.clone();
        plugin.async(() -> add(owner, source, copy));
    }

    /** Adds items to a player's inventory on their thread; overflow is vaulted. Call on the player thread. */
    public static void giveOrVault(DonutSMPCore plugin, Player p, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return;
        Map<Integer, ItemStack> left = p.getInventory().addItem(item.clone());
        for (ItemStack remainder : left.values()) {
            plugin.claims().addAsync(p.getUniqueId(), "overflow", remainder);
        }
        if (!left.isEmpty()) {
            Messages.actionBar(p, "<" + Messages.CYAN + ">Inventory full — overflow sent to /claim</" + Messages.CYAN + ">");
        }
    }

    /** Blocking list; call from async threads. */
    public List<Entry> list(UUID owner) {
        try {
            return plugin.db().tx(c -> {
                List<Entry> out = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, source_type, item_base64, created_at FROM claim_vault WHERE owner_uuid = ? ORDER BY created_at ASC")) {
                    ps.setString(1, owner.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            ItemStack item = decode(rs.getString("item_base64"));
                            if (item != null) out.add(new Entry(rs.getLong("id"), rs.getString("source_type"), item, rs.getLong("created_at")));
                        }
                    }
                }
                return out;
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("claim list failed: " + e.getMessage());
            return List.of();
        }
    }

    /** Blocking delete-one; returns the item when the row existed for this owner. */
    public ItemStack take(UUID owner, long entryId) {
        try {
            ItemStack[] holder = {null};
            plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("SELECT item_base64 FROM claim_vault WHERE id = ? AND owner_uuid = ?")) {
                    ps.setLong(1, entryId);
                    ps.setString(2, owner.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) holder[0] = decode(rs.getString(1));
                    }
                }
                if (holder[0] != null) {
                    try (PreparedStatement ps = c.prepareStatement("DELETE FROM claim_vault WHERE id = ?")) {
                        ps.setLong(1, entryId);
                        ps.executeUpdate();
                    }
                }
                return null;
            });
            return holder[0];
        } catch (SQLException e) {
            plugin.getLogger().warning("claim take failed: " + e.getMessage());
            return null;
        }
    }

    public static String encode(ItemStack item) {
        return Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(new ItemStack[]{item.clone()}));
    }

    public static ItemStack decode(String raw) {
        try {
            ItemStack[] items = ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(raw));
            return items.length == 0 ? null : items[0];
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String describe(ItemStack item) {
        StringBuilder sb = new StringBuilder(pretty(item.getType()));
        if (item.getAmount() > 1) sb.append(" x").append(item.getAmount());
        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
            sb.append(" \"").append(Messages.plain(item.getItemMeta().displayName())).append("\"");
        }
        return sb.toString();
    }

    public static String pretty(Material m) {
        String[] parts = m.name().toLowerCase().split("_");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- dialogue

    public void open(Player p) {
        plugin.async(() -> {
            List<Entry> entries = list(p.getUniqueId());
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (entries.isEmpty()) {
                    body.add(Dialogs.text("<gray>Your claim vault is empty. Shop overflow, deliveries and expired listings land here.</gray>"));
                } else {
                    body.add(Dialogs.text("<gray>" + entries.size() + " item stack(s) waiting. Click one to withdraw it.</gray>"));
                }
                List<ActionButton> buttons = new ArrayList<>();
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                for (Entry e : entries) {
                    if (buttons.size() >= 24) break;
                    buttons.add(d.button(p, Messages.mm("<white>" + describe(e.item()) + "</white> <dark_gray>(" + e.source() + "</dark_gray>"),
                        Messages.mm("<gray>Withdraw to your inventory (overflow goes back to the vault)</gray>"), Dialogs.W, (pl, v) -> {
                            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) {
                                plugin.dialogues().error(pl, "This dialog has expired.");
                                return;
                            }
                            plugin.async(() -> {
                                ItemStack item = take(pl.getUniqueId(), e.id());
                                plugin.onPlayer(pl, () -> {
                                    if (!pl.isOnline()) return;
                                    if (item == null) {
                                        plugin.dialogues().error(pl, "That entry is already gone.");
                                        open(pl);
                                        return;
                                    }
                                    giveOrVault(plugin, pl, item);
                                    pl.playSound(pl.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                                    open(pl);
                                });
                            });
                        }));
                }
                if (entries.size() > 24) body.add(Dialogs.text("<gray>Showing 24 of " + entries.size() + " — withdraw some to see the rest.</gray>"));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Claim Vault</bold></" + Messages.PINK + ">"), body,
                    List.<DialogInput>of(), buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    public void command(Player p) {
        if (p == null) return;
        open(p);
    }

    @SuppressWarnings("unused")
    private static BukkitUnused bukkitUnused() { return null; }
    private interface BukkitUnused {}
}
