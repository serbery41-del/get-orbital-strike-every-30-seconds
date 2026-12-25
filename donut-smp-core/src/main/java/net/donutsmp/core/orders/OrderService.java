package net.donutsmp.core.orders;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.ah.AuctionService;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import net.donutsmp.core.economy.ClaimService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Player buy orders with full escrow: the creator's money is locked in the database at creation,
 * fillers are paid instantly per item (partial fills welcome), delivered items go to the creator's
 * inventory or Claim Vault, and expiry/cancellation refunds the remaining escrow.
 */
public final class OrderService {
    public static final class Order {
        public long id;
        public UUID creator;
        public String creatorName;
        public String material;
        public ItemStack prototype;
        public long qtyTotal;
        public long qtyFilled;
        public long unitPriceCents;
        public long escrowRemaining;
        public long expiresAt;
        public String status;
        public long createdAt;

        public long remaining() { return qtyTotal - qtyFilled; }
    }

    private static final int PAGE_SIZE = 8;

    private final DonutSMPCore plugin;

    public OrderService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    /** Pure helpers (unit-tested). */
    public static long escrowTotal(long qty, long unitCents) {
        return Math.multiplyExact(qty, unitCents);
    }

    public static long payout(long unitCents, long amount) {
        return Math.multiplyExact(unitCents, amount);
    }

    // ---------------------------------------------------------------- DB (blocking)

    private Order row(ResultSet rs) throws SQLException {
        Order o = new Order();
        o.id = rs.getLong("id");
        o.creator = UUID.fromString(rs.getString("creator_uuid"));
        o.creatorName = rs.getString("creator_name");
        o.material = rs.getString("material");
        o.prototype = ClaimService.decode(rs.getString("item_signature"));
        o.qtyTotal = rs.getLong("qty_total");
        o.qtyFilled = rs.getLong("qty_filled");
        o.unitPriceCents = rs.getLong("unit_price");
        o.escrowRemaining = rs.getLong("escrow_remaining");
        o.expiresAt = rs.getLong("expires_at");
        o.status = rs.getString("status");
        o.createdAt = rs.getLong("created_at");
        return o;
    }

    private List<Order> query(String sql, Consumer<PreparedStatement> bind) {
        try {
            return plugin.db().tx(c -> {
                List<Order> out = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement(sql)) {
                    bind.accept(ps);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Order o = row(rs);
                            if (o.prototype != null) out.add(o);
                        }
                    }
                }
                return out;
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("Order query failed: " + e.getMessage());
            return List.of();
        }
    }

    private Order fetchOne(long id) {
        List<Order> rows = query("SELECT * FROM buy_orders WHERE id = ?", ps -> {
            try { ps.setLong(1, id); } catch (SQLException e) { throw new RuntimeException(e); }
        });
        return rows.isEmpty() ? null : rows.get(0);
    }

    // ---------------------------------------------------------------- create

    public void openCreate(Player p, String error, String materialPreset, String qtyPreset, String pricePreset) {
        Dialogs d = plugin.dialogues().dialogs();
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        body.add(Dialogs.text("<gray>Post a buy order: escrow = quantity × unit price, deducted now and locked safely. Orders last " + plugin.cfg().orderDays + " days; unfilled escrow is refunded on expiry or cancel.</gray>"));
        String preset = materialPreset;
        if (preset == null || preset.isEmpty()) {
            ItemStack held = p.getInventory().getItemInMainHand();
            preset = held != null && held.getType() != Material.AIR ? held.getType().name() : "";
        }
        List<DialogInput> inputs = List.of(
            DialogInput.text("material", Messages.mm("<gray>Item (material name, e.g. DIAMOND)</gray>")).width(Dialogs.WIDE).maxLength(32).initial(preset).build(),
            DialogInput.text("qty", Messages.mm("<gray>Quantity (1–100000)</gray>")).width(Dialogs.WIDE).maxLength(10).initial(qtyPreset == null ? "64" : qtyPreset).build(),
            DialogInput.text("price", Messages.mm("<gray>Price per item ($) — 250, 1.5k, 2M</gray>")).width(Dialogs.WIDE).maxLength(24).initial(pricePreset == null ? "" : pricePreset).build());
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, Messages.mm("<white>Use held item</white>"), null, Dialogs.W, (pl, v) -> {
            ItemStack held = pl.getInventory().getItemInMainHand();
            String mat = held != null && held.getType() != Material.AIR ? held.getType().name() : "";
            openCreate(pl, held == null || held.getType() == Material.AIR ? "Hold an item first, then press Use held item." : null, mat, v.getText("qty"), v.getText("price"));
        }));
        buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Create order (escrow)</bold></" + Messages.GREEN + ">"), null, Dialogs.W, (pl, v) -> {
            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
            String matText = v.getText("material") == null ? "" : v.getText("material").trim().toUpperCase();
            String qtyText = v.getText("qty");
            String priceText = v.getText("price");
            Material material = Material.matchMaterial(matText);
            if (material == null || !material.isItem()) {
                String msg = "Unknown item: " + matText;
                plugin.dialogues().error(pl, msg);
                openCreate(pl, msg, matText, qtyText, priceText);
                return;
            }
            long qty;
            long unit;
            try {
                qty = Messages.parseWhole(qtyText);
                if (qty < 1 || qty > 100000) throw new IllegalArgumentException("Quantity must be 1–100000.");
                unit = Messages.parseMoney(priceText);
                if (unit <= 0) throw new IllegalArgumentException("Unit price must be positive.");
            } catch (IllegalArgumentException e) {
                plugin.dialogues().error(pl, e.getMessage());
                openCreate(pl, e.getMessage(), matText, qtyText, priceText);
                return;
            }
            long escrow;
            try {
                escrow = escrowTotal(qty, unit);
            } catch (ArithmeticException e) {
                plugin.dialogues().error(pl, "Total escrow overflow.");
                return;
            }
            UUID creator = pl.getUniqueId();
            ItemStack prototype = new ItemStack(material, 1);
            plugin.async(() -> {
                boolean debited = plugin.economy().debit(creator, escrow, "order_escrow", material.name());
                if (!debited) {
                    plugin.onPlayer(pl, () -> {
                        String msg = "Escrow needs " + Messages.money(escrow) + " — balance too low.";
                        plugin.dialogues().error(pl, msg);
                        openCreate(pl, msg, matText, qtyText, priceText);
                    });
                    return;
                }
                try {
                    plugin.db().tx(c -> {
                        try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO buy_orders (creator_uuid, creator_name, material, item_signature, qty_total, qty_filled, unit_price, escrow_remaining, expires_at, status, created_at) VALUES (?, ?, ?, ?, ?, 0, ?, ?, ?, 'active', ?)")) {
                            ps.setString(1, creator.toString());
                            ps.setString(2, pl.getName());
                            ps.setString(3, material.name());
                            ps.setString(4, ClaimService.encode(prototype));
                            ps.setLong(5, qty);
                            ps.setLong(6, unit);
                            ps.setLong(7, escrow);
                            ps.setLong(8, System.currentTimeMillis() + plugin.cfg().orderDays * 86_400_000L);
                            ps.setLong(9, System.currentTimeMillis());
                            ps.executeUpdate();
                        }
                        return null;
                    });
                } catch (SQLException e) {
                    plugin.getLogger().warning("Order insert failed: " + e.getMessage());
                    plugin.economy().credit(creator, escrow, "order_escrow_refund", material.name());
                    plugin.onPlayer(pl, () -> {
                        plugin.dialogues().error(pl, "Order creation failed — escrow refunded.");
                        openCreate(pl, "Order creation failed — escrow refunded.", matText, qtyText, priceText);
                    });
                    return;
                }
                plugin.redis().publish("order_created", pl.getName() + " " + material + " x" + qty + " @" + unit);
                plugin.onPlayer(pl, () -> {
                    if (!pl.isOnline()) return;
                    pl.closeDialog();
                    pl.playSound(pl.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                    Messages.send(pl, "<" + Messages.GREEN + ">Buy order posted: " + qty + "× " + ClaimService.pretty(material) + " @ " + Messages.money(unit) + " (escrow " + Messages.money(escrow) + ").</" + Messages.GREEN + ">");
                });
            });
        }));
        buttons.add(d.button(p, Messages.mm("<gray>← Orders home</gray>"), null, Dialogs.W, (pl, v) -> openHub(pl)));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Create buy order</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    // ---------------------------------------------------------------- browse + fill

    public void openBrowse(Player p, int page, String error) {
        plugin.async(() -> {
            List<Order> all = query("SELECT * FROM buy_orders WHERE status = 'active' ORDER BY unit_price DESC, created_at DESC LIMIT 1000", ps -> {});
            int pages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
            int pg = Math.max(0, Math.min(page, pages - 1));
            List<Order> slice = all.subList(pg * PAGE_SIZE, Math.min(all.size(), (pg + 1) * PAGE_SIZE));
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                body.add(Dialogs.text("<gray>Highest-paying orders first — page " + (pg + 1) + "/" + pages + "</gray>"));
                List<ActionButton> buttons = new ArrayList<>();
                for (Order o : slice) {
                    buttons.add(d.button(p, Messages.mm("<white>" + ClaimService.describe(o.prototype) + " ×" + o.remaining() + "</white>"),
                        Messages.mm("<" + Messages.GREEN + ">" + Messages.money(o.unitPriceCents) + "</" + Messages.GREEN + "> <gray>each · buyer " + o.creatorName + " · filled " + o.qtyFilled + "/" + o.qtyTotal + "</gray>"),
                        Dialogs.W, (pl, v) -> openFill(pl, o.id, null)));
                }
                if (pg > 0) buttons.add(d.button(p, Messages.mm("<gray>← Previous</gray>"), null, Dialogs.W, (pl, v) -> openBrowse(pl, pg - 1, null)));
                if (pg < pages - 1) buttons.add(d.button(p, Messages.mm("<gray>Next →</gray>"), null, Dialogs.W, (pl, v) -> openBrowse(pl, pg + 1, null)));
                buttons.add(d.button(p, Messages.mm("<gray>← Orders home</gray>"), null, Dialogs.W, (pl, v) -> openHub(pl)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Active buy orders</bold></" + Messages.PINK + ">"), body,
                    List.<DialogInput>of(), buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    /** Counts matching stacks in storage (isSimilar ignores amount). Player thread. */
    private long countMatching(Player p, ItemStack prototype) {
        long total = 0;
        for (ItemStack item : p.getInventory().getStorageContents()) {
            if (item != null && item.isSimilar(prototype)) total += item.getAmount();
        }
        return total;
    }

    /** Removes up to {@code wanted} matching items on the player thread; returns the removed stacks. */
    private List<ItemStack> removeMatching(Player p, ItemStack prototype, long wanted) {
        List<ItemStack> removed = new ArrayList<>();
        long left = wanted;
        ItemStack[] storage = p.getInventory().getStorageContents();
        for (int i = 0; i < storage.length && left > 0; i++) {
            ItemStack item = storage[i];
            if (item == null || !item.isSimilar(prototype)) continue;
            int take = (int) Math.min(item.getAmount(), left);
            ItemStack taken = item.clone();
            taken.setAmount(take);
            removed.add(taken);
            int remain = item.getAmount() - take;
            storage[i] = remain <= 0 ? null : item.clone();
            if (remain > 0) storage[i].setAmount(remain);
            left -= take;
        }
        if (!removed.isEmpty()) p.getInventory().setStorageContents(storage);
        return removed;
    }

    private static long removedAmount(List<ItemStack> stacks) {
        long total = 0;
        for (ItemStack s : stacks) total += s.getAmount();
        return total;
    }

    public void openFill(Player p, long orderId, String error) {
        plugin.async(() -> {
            Order o = fetchOne(orderId);
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                if (o == null || !"active".equals(o.status)) {
                    openBrowse(p, 0, "That order is no longer active.");
                    return;
                }
                long mine = countMatching(p, o.prototype);
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                body.add(Dialogs.text(
                    "<white><bold>" + ClaimService.pretty(o.prototype.getType()) + "</bold></white>\n"
                        + "<gray>Buyer</gray> <white>" + o.creatorName + "</white> <gray>·</gray> <" + Messages.GREEN + ">" + Messages.money(o.unitPriceCents) + "</" + Messages.GREEN + "> <gray>each</gray>\n"
                        + "<gray>Still needed</gray> <white>" + o.remaining() + "</white> <gray>· you have</gray> <white>" + mine + "</white>\n"
                        + "<gray>Delivered to the buyer's inventory or /claim vault. Payout is instant.</gray>"));
                List<DialogInput> inputs = List.of(DialogInput.text("amount", Messages.mm("<gray>Amount to sell</gray>"))
                    .width(Dialogs.WIDE).maxLength(10).initial(String.valueOf(Math.min(mine, o.remaining()))).build());
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                List<ActionButton> buttons = new ArrayList<>();
                buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Fill order (typed amount)</bold></" + Messages.GREEN + ">"), null, Dialogs.W, (pl, v) -> {
                    if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                    long amount;
                    try {
                        amount = Messages.parseWhole(v.getText("amount"));
                    } catch (IllegalArgumentException e) {
                        plugin.dialogues().error(pl, e.getMessage());
                        openFill(pl, orderId, e.getMessage());
                        return;
                    }
                    fill(pl, o, amount);
                }));
                buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Fill max (" + Math.min(mine, o.remaining()) + ")</bold></" + Messages.GREEN + ">"), null, Dialogs.W, (pl, v) -> {
                    if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                    fill(pl, o, Math.min(countMatching(pl, o.prototype), o.remaining()));
                }));
                buttons.add(d.button(p, Messages.mm("<gray>← Back to orders</gray>"), null, Dialogs.W, (pl, v) -> openBrowse(pl, 0, null)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Fill order</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    private void fill(Player p, Order o, long requested) {
        if (requested <= 0) {
            plugin.dialogues().error(p, "You have none of that item to sell.");
            openFill(p, o.id, "You have none of that item to sell.");
            return;
        }
        long amount = Math.min(requested, o.remaining());
        List<ItemStack> removed = removeMatching(p, o.prototype, amount);
        long actual = removedAmount(removed);
        if (actual <= 0) {
            plugin.dialogues().error(p, "You have none of that item to sell.");
            openFill(p, o.id, "You have none of that item to sell.");
            return;
        }
        amount = actual;
        long pay = payout(o.unitPriceCents, amount);
        final long fillAmount = amount;
        plugin.async(() -> {
            boolean[] deliveredOffline = {false};
            boolean ok;
            try {
                ok = plugin.db().tx(c -> {
                    int updated;
                    try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE buy_orders SET qty_filled = qty_filled + ?, escrow_remaining = escrow_remaining - ? WHERE id = ? AND status = 'active' AND escrow_remaining >= ? AND qty_total - qty_filled >= ?")) {
                        ps.setLong(1, fillAmount);
                        ps.setLong(2, pay);
                        ps.setLong(3, o.id);
                        ps.setLong(4, pay);
                        ps.setLong(5, fillAmount);
                        updated = ps.executeUpdate();
                    }
                    if (updated != 1) return false;
                    // complete?
                    try (PreparedStatement ps = c.prepareStatement("SELECT qty_filled, qty_total FROM buy_orders WHERE id = ?")) {
                        ps.setLong(1, o.id);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next() && rs.getLong(1) >= rs.getLong(2)) {
                                try (PreparedStatement up = c.prepareStatement("UPDATE buy_orders SET status = 'filled' WHERE id = ?")) {
                                    up.setLong(1, o.id);
                                    up.executeUpdate();
                                }
                            }
                        }
                    }
                    Player creatorOnline = Bukkit.getPlayer(o.creator);
                    if (creatorOnline == null || !creatorOnline.isOnline()) {
                        // vault the delivery inside the same transaction
                        long left = fillAmount;
                        int maxStack = Math.max(1, o.prototype.getMaxStackSize());
                        while (left > 0) {
                            int chunk = (int) Math.min(maxStack, left);
                            ItemStack delivery = o.prototype.clone();
                            delivery.setAmount(chunk);
                            plugin.claims().add(c, o.creator, "order_delivery", delivery);
                            left -= chunk;
                        }
                        deliveredOffline[0] = true;
                    }
                    return true;
                });
            } catch (SQLException e) {
                plugin.getLogger().warning("Order fill failed: " + e.getMessage());
                ok = false;
            }
            if (!ok) {
                plugin.onPlayer(p, () -> {
                    if (!p.isOnline()) return;
                    for (ItemStack item : removed) ClaimService.giveOrVault(plugin, p, item);
                    plugin.dialogues().error(p, "That order just filled up — items returned.");
                    openFill(p, o.id, "That order just filled up — items returned.");
                });
                return;
            }
            plugin.economy().credit(p.getUniqueId(), pay, "order_fill", String.valueOf(o.id));
            plugin.redis().publish("order_filled", o.id + " by " + p.getName() + " x" + fillAmount);
            if (!deliveredOffline[0]) {
                Player creator = Bukkit.getPlayer(o.creator);
                if (creator != null && creator.isOnline()) {
                    plugin.onPlayer(creator, () -> {
                        long left = fillAmount;
                        int maxStack = Math.max(1, o.prototype.getMaxStackSize());
                        while (left > 0) {
                            int chunk = (int) Math.min(maxStack, left);
                            ItemStack delivery = o.prototype.clone();
                            delivery.setAmount(chunk);
                            ClaimService.giveOrVault(plugin, creator, delivery);
                            left -= chunk;
                        }
                        Messages.actionBar(creator, "<" + Messages.GREEN + ">Buy order partially filled (" + fillAmount + "× " + ClaimService.pretty(o.prototype.getType()) + ")</" + Messages.GREEN + ">");
                    });
                }
            }
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                p.closeDialog();
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                Messages.send(p, "<" + Messages.GREEN + ">Order filled: +" + Messages.money(pay) + "</" + Messages.GREEN + "<gray> for " + fillAmount + "× " + ClaimService.pretty(o.prototype.getType()) + ".</gray>");
            });
        });
    }

    // ---------------------------------------------------------------- mine + cancel + expiry

    public void openMine(Player p, String error) {
        plugin.async(() -> {
            List<Order> mine = query("SELECT * FROM buy_orders WHERE creator_uuid = ? AND status = 'active' ORDER BY created_at DESC LIMIT 50", ps -> {
                try { ps.setString(1, p.getUniqueId().toString()); } catch (SQLException e) { throw new RuntimeException(e); }
            });
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                long escrowLocked = mine.stream().mapToLong(o -> o.escrowRemaining).sum();
                body.add(Dialogs.text(mine.isEmpty()
                    ? "<gray>You have no active buy orders.</gray>"
                    : "<gray>" + mine.size() + " active order(s) · escrow locked: <white>" + Messages.money(escrowLocked) + "</white></gray>"));
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                List<ActionButton> buttons = new ArrayList<>();
                for (Order o : mine) {
                    buttons.add(d.button(p, Messages.mm("<white>" + ClaimService.describe(o.prototype) + "</white> <gray>remaining ×" + o.remaining() + "</gray>"),
                        Messages.mm("<gray>" + Messages.money(o.unitPriceCents) + " each · escrow " + Messages.money(o.escrowRemaining) + " · ends in " + AuctionService.timeLeft(o.expiresAt) + "</gray>"),
                        Dialogs.W, (pl, v) -> openFill(pl, o.id, null)));
                    buttons.add(d.button(p, Messages.mm("<" + Messages.RED + ">Cancel + refund</" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> {
                        if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                        cancelOrder(pl, o.id, () -> openMine(pl, null));
                    }));
                }
                buttons.add(d.button(p, Messages.mm("<gray>← Orders home</gray>"), null, Dialogs.W, (pl, v) -> openHub(pl)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>My buy orders</bold></" + Messages.PINK + ">"), body,
                    List.<DialogInput>of(), buttons, 2, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    private void cancelOrder(Player p, long orderId, Runnable after) {
        plugin.async(() -> {
            long[] refund = {0};
            boolean ok;
            try {
                ok = plugin.db().tx(c -> {
                    long escrow = 0;
                    try (PreparedStatement ps = c.prepareStatement("SELECT escrow_remaining FROM buy_orders WHERE id = ? AND status = 'active'")) {
                        ps.setLong(1, orderId);
                        try (ResultSet rs = ps.executeQuery()) { if (rs.next()) escrow = rs.getLong(1); else return false; }
                    }
                    int updated;
                    try (PreparedStatement ps = c.prepareStatement("UPDATE buy_orders SET status = 'cancelled', escrow_remaining = 0 WHERE id = ? AND status = 'active'")) {
                        ps.setLong(1, orderId);
                        updated = ps.executeUpdate();
                    }
                    if (updated != 1) return false;
                    refund[0] = escrow;
                    return true;
                });
            } catch (SQLException e) {
                ok = false;
            }
            if (ok && refund[0] > 0) plugin.economy().credit(p.getUniqueId(), refund[0], "order_cancel_refund", String.valueOf(orderId));
            final boolean success = ok;
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                if (success) Messages.send(p, "<gray>Order cancelled — escrow refunded: <white>" + Messages.money(refund[0]) + "</white>.</gray>");
                after.run();
            });
        });
    }

    /** Expires due orders and refunds remaining escrow to creators. */
    public void sweepExpired() {
        List<Order> due = query("SELECT * FROM buy_orders WHERE status = 'active' AND expires_at <= ? LIMIT 100", ps -> {
            try { ps.setLong(1, System.currentTimeMillis()); } catch (SQLException e) { throw new RuntimeException(e); }
        });
        for (Order o : due) {
            long[] refund = {0};
            try {
                boolean changed = plugin.db().tx(c -> {
                    int updated;
                    try (PreparedStatement ps = c.prepareStatement("UPDATE buy_orders SET status = 'expired', escrow_remaining = 0 WHERE id = ? AND status = 'active'")) {
                        ps.setLong(1, o.id);
                        updated = ps.executeUpdate();
                    }
                    if (updated != 1) return false;
                    refund[0] = o.escrowRemaining;
                    return true;
                });
                if (changed && refund[0] > 0) {
                    plugin.economy().credit(o.creator, refund[0], "order_expired_refund", String.valueOf(o.id));
                    Player creator = Bukkit.getPlayer(o.creator);
                    if (creator != null && creator.isOnline()) {
                        plugin.onPlayer(creator, () -> Messages.actionBar(creator, "<gray>Buy order expired — escrow refunded to your balance.</gray>"));
                    }
                }
            } catch (SQLException e) {
                plugin.getLogger().warning("Order expiry failed for " + o.id + ": " + e.getMessage());
            }
        }
    }

    // ---------------------------------------------------------------- hub + command

    public void openHub(Player p) {
        Dialogs d = plugin.dialogues().dialogs();
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, Messages.mm("<white><bold>Browse active orders</bold></white>"), Messages.mm("<gray>Highest-paying first — sell into them instantly</gray>"), Dialogs.W,
            (pl, v) -> openBrowse(pl, 0, null)));
        buttons.add(d.button(p, Messages.mm("<white><bold>Create new order</bold></white>"), Messages.mm("<gray>Escrow locks your money safely in the database</gray>"), Dialogs.W,
            (pl, v) -> openCreate(pl, null, null, null, null)));
        buttons.add(d.button(p, Messages.mm("<white><bold>My active orders</bold></white>"), null, Dialogs.W,
            (pl, v) -> openMine(pl, null)));
        buttons.add(d.button(p, Messages.mm("<white>Claim vault</white>"), Messages.mm("<gray>Deliveries to you land here when you're offline or full</gray>"), Dialogs.W,
            (pl, v) -> { pl.closeDialog(); plugin.claims().open(pl); }));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Buy Orders</bold></" + Messages.PINK + ">"),
            List.of(Dialogs.text("<gray>Post a price, lock the escrow, and let the server sell to you.</gray>")),
            List.<DialogInput>of(), buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    public void command(Player p) {
        openHub(p);
    }

    public void startTasks() {
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> plugin.async(this::sweepExpired), 1200L, 1200L);
    }

    @SuppressWarnings("unused")
    private Connection unusedConn() { return null; }
}
