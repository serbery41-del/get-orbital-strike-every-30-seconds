package net.donutsmp.core.ah;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import net.donutsmp.core.economy.ClaimService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.ShulkerBox;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;

/**
 * Player Auction House: buy-it-now listings and timed auctions with escrowed bids, a listing fee,
 * shulker-box contents inspection on the detail screen, expiry into the Claim Vault, and
 * search/filter/sort/pagination — all dialogue-driven with single-use action tokens.
 */
public final class AuctionService {
    public static final class Listing {
        public long id;
        public UUID seller;
        public String sellerName;
        public ItemStack item;
        public String material;
        public String category;
        public long priceCents;
        public boolean isBid;
        public long highestBid;
        public UUID highestBidder;
        public long expiresAt;
        public String status;
        public long createdAt;
    }

    private static final int PAGE_SIZE = 8;
    private static final String[] CATEGORIES = {"all", "armor", "weapons", "tools", "shulker", "spawners", "blocks", "consumables", "misc"};
    private static final String[] DURATIONS = {"6", "12", "24", "48"};

    private final DonutSMPCore plugin;

    public AuctionService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    public static String categoryOf(Material m) {
        String byName = categoryOfName(m.name());
        if (byName != null) return byName;
        if (m.isEdible()) return "consumables";
        if (m.isBlock()) return "blocks";
        return "misc";
    }

    /** Name-based AH categories; {@code null} when the material flags (edible/block) must decide. */
    public static String categoryOfName(String name) {
        if (name.contains("SHULKER_BOX")) return "shulker";
        if (name.endsWith("_SPAWNER") || name.equals("SPAWNER")) return "spawners";
        if (name.endsWith("_HELMET") || name.endsWith("_CHESTPLATE") || name.endsWith("_LEGGINGS") || name.endsWith("_BOOTS") || name.equals("ELYTRA")) return "armor";
        if (name.endsWith("_SWORD") || name.endsWith("_AXE") || name.equals("BOW") || name.equals("CROSSBOW") || name.equals("TRIDENT") || name.equals("MACE") || name.endsWith("_SPEAR")) return "weapons";
        if (name.endsWith("_PICKAXE") || name.endsWith("_SHOVEL") || name.endsWith("_HOE") || name.equals("SHEARS") || name.equals("FISHING_ROD")) return "tools";
        if (name.contains("POTION")) return "consumables";
        return null;
    }

    public static String timeLeft(long expiresAt) {
        long ms = expiresAt - System.currentTimeMillis();
        if (ms <= 0) return "expired";
        long mins = ms / 60000L;
        long hours = mins / 60;
        long days = hours / 24;
        if (days > 0) return days + "d " + (hours % 24) + "h";
        if (hours > 0) return hours + "h " + (mins % 60) + "m";
        return Math.max(1, mins) + "m";
    }

    // ---------------------------------------------------------------- DB (blocking)

    private Listing row(ResultSet rs) throws SQLException {
        Listing l = new Listing();
        l.id = rs.getLong("id");
        l.seller = UUID.fromString(rs.getString("seller_uuid"));
        l.sellerName = rs.getString("seller_name");
        l.item = ClaimService.decode(rs.getString("item_base64"));
        l.material = rs.getString("material");
        l.category = rs.getString("category");
        l.priceCents = rs.getLong("price");
        l.isBid = rs.getBoolean("is_bid");
        l.highestBid = rs.getLong("highest_bid");
        String hb = rs.getString("highest_bidder_uuid");
        l.highestBidder = hb == null ? null : UUID.fromString(hb);
        l.expiresAt = rs.getLong("expires_at");
        l.status = rs.getString("status");
        l.createdAt = rs.getLong("created_at");
        return l;
    }

    private List<Listing> query(String sql, Consumer<PreparedStatement> bind) {
        try {
            return plugin.db().tx(c -> {
                List<Listing> out = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement(sql)) {
                    bind.accept(ps);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) out.add(row(rs));
                    }
                }
                return out;
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("AH query failed: " + e.getMessage());
            return List.of();
        }
    }

    private Listing fetchOne(long id) {
        List<Listing> rows = query("SELECT * FROM auction_listings WHERE id = ?", ps -> {
            try { ps.setLong(1, id); } catch (SQLException e) { throw new RuntimeException(e); }
        });
        return rows.isEmpty() ? null : rows.get(0);
    }

    private List<Listing> activeListings() {
        List<Listing> rows = query("SELECT * FROM auction_listings WHERE status = 'active' ORDER BY created_at DESC LIMIT 1000", ps -> {});
        return rows.stream().filter(l -> l.item != null).toList();
    }

    private boolean markStatus(long id, String status) {
        try {
            return plugin.db().tx(c -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE auction_listings SET status = ? WHERE id = ? AND status = 'active'")) {
                    ps.setString(1, status);
                    ps.setLong(2, id);
                    return ps.executeUpdate() == 1;
                }
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("AH markStatus failed: " + e.getMessage());
            return false;
        }
    }

    private record BidOutcome(boolean success, UUID previousBidder, long previousBid) {}

    /** Conditional bid update in one transaction: only raises the highest bid when still active and outbid. */
    private BidOutcome placeBidTx(long id, long bid, UUID bidder) {
        try {
            return plugin.db().tx(c -> {
                UUID prev = null;
                long prevBid = 0;
                long expires;
                String status;
                try (PreparedStatement ps = c.prepareStatement("SELECT highest_bid, highest_bidder_uuid, expires_at, status FROM auction_listings WHERE id = ?")) {
                    ps.setLong(1, id);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) return new BidOutcome(false, null, 0);
                        prevBid = rs.getLong(1);
                        String pb = rs.getString(2);
                        prev = pb == null ? null : UUID.fromString(pb);
                        expires = rs.getLong(3);
                        status = rs.getString(4);
                    }
                }
                if (!"active".equals(status) || System.currentTimeMillis() > expires || bid <= prevBid) return new BidOutcome(false, null, 0);
                int updated;
                try (PreparedStatement ps = c.prepareStatement("UPDATE auction_listings SET highest_bid = ?, highest_bidder_uuid = ? WHERE id = ? AND status = 'active' AND highest_bid < ?")) {
                    ps.setLong(1, bid);
                    ps.setString(2, bidder.toString());
                    ps.setLong(3, id);
                    ps.setLong(4, bid);
                    updated = ps.executeUpdate();
                }
                return updated == 1 ? new BidOutcome(true, prev, prevBid) : new BidOutcome(false, null, 0);
            });
        } catch (SQLException e) {
            plugin.getLogger().warning("AH placeBid failed: " + e.getMessage());
            return new BidOutcome(false, null, 0);
        }
    }

    // ---------------------------------------------------------------- create listing

    /** Creates a listing from the held item. {@code done} receives null on success or an error message. Runs callbacks on the player thread. */
    public void createListing(Player p, long priceCents, int hours, boolean isBid, Consumer<String> done) {
        ItemStack held = p.getInventory().getItemInMainHand();
        if (held == null || held.getType() == Material.AIR) {
            done.accept("Hold the item you want to list in your main hand.");
            return;
        }
        ItemStack item = held.clone();
        long fee = (long) Math.ceil(priceCents * plugin.cfg().ahFeePercent / 100.0);
        UUID id = p.getUniqueId();
        plugin.async(() -> {
            if (fee > 0 && !plugin.economy().debit(id, fee, "ah_fee", item.getType().name())) {
                plugin.onPlayer(p, () -> done.accept("Not enough money for the listing fee (" + Messages.money(fee) + ")."));
                return;
            }
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) {
                    plugin.async(() -> { if (fee > 0) plugin.economy().credit(id, fee, "ah_fee_refund", null); });
                    return;
                }
                // remove the listed stack from the main hand
                ItemStack now = p.getInventory().getItemInMainHand();
                if (now == null || now.getType() != item.getType()) {
                    if (fee > 0) plugin.async(() -> plugin.economy().credit(id, fee, "ah_fee_refund", null));
                    done.accept("The item in your hand changed.");
                    return;
                }
                if (now.getAmount() <= 1) p.getInventory().setItemInMainHand(null);
                else now.setAmount(now.getAmount() - 1);
                plugin.async(() -> {
                    try {
                        plugin.db().tx(c -> {
                            try (PreparedStatement ps = c.prepareStatement(
                                "INSERT INTO auction_listings (seller_uuid, seller_name, item_base64, material, category, price, is_bid, highest_bid, highest_bidder_uuid, expires_at, status, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'active', ?)")) {
                                ps.setString(1, id.toString());
                                ps.setString(2, p.getName());
                                ps.setString(3, ClaimService.encode(item));
                                ps.setString(4, item.getType().name());
                                ps.setString(5, categoryOf(item.getType()));
                                ps.setLong(6, priceCents);
                                ps.setBoolean(7, isBid);
                                ps.setLong(8, 0);
                                ps.setString(9, null);
                                ps.setLong(10, System.currentTimeMillis() + hours * 3600_000L);
                                ps.setLong(11, System.currentTimeMillis());
                                ps.executeUpdate();
                            }
                            return null;
                        });
                        plugin.redis().publish("ah_listed", p.getName() + " " + item.getType() + " " + priceCents);
                        plugin.onPlayer(p, () -> { if (p.isOnline()) done.accept(null); });
                    } catch (SQLException e) {
                        plugin.getLogger().warning("AH insert failed: " + e.getMessage());
                        if (fee > 0) plugin.economy().credit(id, fee, "ah_fee_refund", null);
                        plugin.onPlayer(p, () -> ClaimService.giveOrVault(plugin, p, item));
                        plugin.onPlayer(p, () -> done.accept("Listing failed — item and fee returned."));
                    }
                });
            });
        });
    }

    // ---------------------------------------------------------------- expiry sweep

    /** Expires due listings: sold auctions pay the seller and vault the item to the winner; unsold items return to the seller's vault. */
    public void sweepExpired() {
        List<Listing> due = query("SELECT * FROM auction_listings WHERE status = 'active' AND expires_at <= ? LIMIT 100", ps -> {
            try { ps.setLong(1, System.currentTimeMillis()); } catch (SQLException e) { throw new RuntimeException(e); }
        });
        for (Listing l : due) {
            if (l.item == null) continue;
            boolean soldAuction = l.isBid && l.highestBidder != null && l.highestBid > 0;
            String newStatus = soldAuction ? "sold" : "expired_returned";
            UUID deliverTo = soldAuction ? l.highestBidder : l.seller;
            try {
                boolean changed = plugin.db().tx(c -> {
                    int updated;
                    try (PreparedStatement ps = c.prepareStatement("UPDATE auction_listings SET status = ? WHERE id = ? AND status = 'active'")) {
                        ps.setString(1, newStatus);
                        ps.setLong(2, l.id);
                        updated = ps.executeUpdate();
                    }
                    if (updated != 1) return false;
                    plugin.claims().add(c, deliverTo, soldAuction ? "ah_won" : "ah_expired", l.item);
                    return true;
                });
                if (!changed) continue;
                if (soldAuction) {
                    plugin.economy().credit(l.seller, l.highestBid, "ah_sale", String.valueOf(l.id));
                    Player winner = Bukkit.getPlayer(l.highestBidder);
                    if (winner != null && winner.isOnline()) {
                        plugin.onPlayer(winner, () -> Messages.send(winner, "<" + Messages.GREEN + ">You won an auction — the item is in /claim.</" + Messages.GREEN + ">"));
                    }
                }
                plugin.redis().publish("ah_expired", l.id + " " + newStatus);
            } catch (SQLException e) {
                plugin.getLogger().warning("AH expiry failed for listing " + l.id + ": " + e.getMessage());
            }
        }
    }

    // ---------------------------------------------------------------- dialogues

    public void command(Player p, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("claims")) {
            plugin.claims().open(p);
            return;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("sell")) {
            long price;
            try {
                price = Messages.parseMoney(args[1]);
            } catch (IllegalArgumentException e) {
                Messages.send(p, "<" + Messages.RED + ">Invalid price: " + args[1] + "</" + Messages.RED + ">");
                return;
            }
            if (price <= 0) {
                Messages.send(p, "<" + Messages.RED + ">Price must be positive.</" + Messages.RED + ">");
                return;
            }
            createListing(p, price, 24, false, error -> {
                if (error == null) {
                    long fee = (long) Math.ceil(price * plugin.cfg().ahFeePercent / 100.0);
                    Messages.send(p, "<" + Messages.GREEN + ">Listed for " + Messages.money(price) + "</" + Messages.GREEN + "<gray> (fee " + Messages.money(fee) + ", net " + Messages.money(price - fee) + ").</gray>");
                    plugin.dialogues().success(p);
                } else {
                    Messages.send(p, "<" + Messages.RED + ">" + error + "</" + Messages.RED + ">");
                }
            });
            return;
        }
        openHub(p);
    }

    public void openHub(Player p) {
        Dialogs d = plugin.dialogues().dialogs();
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, Messages.mm("<white><bold>Browse</bold></white>"), Messages.mm("<gray>Search, filter and sort active listings</gray>"), Dialogs.W,
            (pl, v) -> openBrowse(pl, "", "all", "newest", 0, null)));
        buttons.add(d.button(p, Messages.mm("<white><bold>Create listing</bold></white>"), Messages.mm("<gray>List the item in your main hand</gray>"), Dialogs.W,
            (pl, v) -> openCreate(pl, null, null)));
        buttons.add(d.button(p, Messages.mm("<white><bold>My listings</bold></white>"), null, Dialogs.W,
            (pl, v) -> openMine(pl, null)));
        buttons.add(d.button(p, Messages.mm("<white>Claim vault</white>"), Messages.mm("<gray>Expired/sold deliveries live here</gray>"), Dialogs.W,
            (pl, v) -> { pl.closeDialog(); plugin.claims().open(pl); }));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Auction House</bold></" + Messages.PINK + ">"),
            List.of(Dialogs.text("<gray>Player marketplace. Listing fee " + plugin.cfg().ahFeePercent + "% · expired items go to <white>/claim</white>.</gray>")),
            List.<DialogInput>of(), buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    private List<SingleOptionDialogInput.OptionEntry> categoryOptions(String selected) {
        List<SingleOptionDialogInput.OptionEntry> opts = new ArrayList<>();
        for (String c : CATEGORIES) opts.add(SingleOptionDialogInput.OptionEntry.create(c, Messages.mm("<white>" + c + "</white>"), c.equals(selected)));
        return opts;
    }

    private List<SingleOptionDialogInput.OptionEntry> sortOptions(String selected) {
        Map<String, String> sorts = Map.of(
            "newest", "Newest listed", "ending", "Ending soonest", "price_asc", "Lowest price",
            "price_desc", "Highest price", "unit", "Best unit value");
        List<SingleOptionDialogInput.OptionEntry> opts = new ArrayList<>();
        for (Map.Entry<String, String> e : sorts.entrySet()) {
            opts.add(SingleOptionDialogInput.OptionEntry.create(e.getKey(), Messages.mm("<white>" + e.getValue() + "</white>"), e.getKey().equals(selected)));
        }
        return opts;
    }

    public void openBrowse(Player p, String search, String category, String sort, int page, String error) {
        plugin.async(() -> {
            List<Listing> all = activeListings();
            String needle = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
            List<Listing> filtered = new ArrayList<>();
            for (Listing l : all) {
                if (!"all".equals(category) && !category.equals(l.category)) continue;
                if (!needle.isEmpty()) {
                    String hay = (ClaimService.pretty(l.item.getType()) + " " + l.material + " " + l.sellerName + " " + enchantText(l.item)).toLowerCase(Locale.ROOT);
                    if (!hay.contains(needle)) continue;
                }
                filtered.add(l);
            }
            Comparator<Listing> cmp = switch (sort) {
                case "price_asc" -> Comparator.comparingLong((Listing l) -> l.priceCents);
                case "price_desc" -> Comparator.<Listing>comparingLong((Listing l) -> l.priceCents).reversed();
                case "ending" -> Comparator.comparingLong((Listing l) -> l.expiresAt);
                case "unit" -> Comparator.comparingDouble((Listing l) -> (double) l.priceCents / Math.max(1, l.item.getAmount()));
                default -> Comparator.<Listing>comparingLong((Listing l) -> l.createdAt).reversed();
            };
            filtered.sort(cmp);
            int pages = Math.max(1, (filtered.size() + PAGE_SIZE - 1) / PAGE_SIZE);
            int pg = Math.max(0, Math.min(page, pages - 1));
            List<Listing> slice = filtered.subList(pg * PAGE_SIZE, Math.min(filtered.size(), (pg + 1) * PAGE_SIZE));
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                body.add(Dialogs.text("<gray>" + filtered.size() + " active listing(s) — page " + (pg + 1) + "/" + pages + "</gray>"));
                List<DialogInput> inputs = List.of(
                    DialogInput.text("search", Messages.mm("<gray>Search item or seller</gray>")).width(Dialogs.WIDE).maxLength(32).initial(search == null ? "" : search).build(),
                    DialogInput.singleOption("category", Messages.mm("<gray>Category</gray>"), categoryOptions(category)).width(Dialogs.WIDE).build(),
                    DialogInput.singleOption("sort", Messages.mm("<gray>Sort</gray>"), sortOptions(sort)).width(Dialogs.WIDE).build());
                List<ActionButton> buttons = new ArrayList<>();
                buttons.add(d.button(p, Messages.mm("<white>Apply filters</white>"), null, Dialogs.W, (pl, v) -> {
                    String s = v.getText("search") == null ? "" : v.getText("search");
                    openBrowse(pl, s, v.getText("category"), v.getText("sort"), 0, null);
                }));
                for (Listing l : slice) {
                    String priceText = l.isBid
                        ? "<" + Messages.CYAN + ">Bid " + Messages.moneyCompact(Math.max(l.highestBid, l.priceCents)) + "</" + Messages.CYAN + ">"
                        : "<" + Messages.GREEN + ">" + Messages.moneyCompact(l.priceCents) + "</" + Messages.GREEN + ">";
                    buttons.add(d.button(p, Messages.mm("<white>" + ClaimService.describe(l.item) + "</white>"),
                        Messages.mm(priceText + " <gray>· seller " + l.sellerName + " · ends in " + timeLeft(l.expiresAt) + "</gray>"), Dialogs.W,
                        (pl, v) -> openDetail(pl, l.id, search, category, sort, pg, null)));
                }
                if (pg > 0) buttons.add(d.button(p, Messages.mm("<gray>← Previous</gray>"), null, Dialogs.W, (pl, v) -> openBrowse(pl, search, category, sort, pg - 1, null)));
                if (pg < pages - 1) buttons.add(d.button(p, Messages.mm("<gray>Next →</gray>"), null, Dialogs.W, (pl, v) -> openBrowse(pl, search, category, sort, pg + 1, null)));
                buttons.add(d.button(p, Messages.mm("<gray>← AH home</gray>"), null, Dialogs.W, (pl, v) -> openHub(pl)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Auction House</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    private String enchantText(ItemStack item) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Enchantment, Integer> e : item.getEnchantments().entrySet()) {
            sb.append(e.getKey().getKey().getKey()).append(' ');
        }
        return sb.toString();
    }

    public void openDetail(Player p, long listingId, String search, String category, String sort, int page, String error) {
        plugin.async(() -> {
            Listing l = fetchOne(listingId);
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                if (l == null || !"active".equals(l.status)) {
                    openBrowse(p, search, category, sort, page, "That listing is no longer available.");
                    return;
                }
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                StringBuilder sb = new StringBuilder();
                sb.append("<white><bold>").append(ClaimService.describe(l.item)).append("</bold></white>\n");
                if (!l.item.getEnchantments().isEmpty()) {
                    sb.append("<gray>Enchants:</gray> <white>");
                    l.item.getEnchantments().forEach((ench, lvl) -> sb.append(ench.getKey().getKey()).append(" ").append(lvl).append(", "));
                    sb.append("</white>\n");
                }
                sb.append("<gray>Seller</gray> <white>").append(l.sellerName).append("</white>\n");
                if (l.isBid) {
                    long current = Math.max(l.highestBid, l.priceCents);
                    sb.append("<gray>Type</gray> <").append(Messages.CYAN).append(">Timed auction</").append(Messages.CYAN).append(">\n");
                    sb.append("<gray>Current bid</gray> <").append(Messages.GREEN).append(">").append(Messages.money(current)).append("</").append(Messages.GREEN).append(">\n");
                } else {
                    sb.append("<gray>Buy now</gray> <").append(Messages.GREEN).append(">").append(Messages.money(l.priceCents)).append("</").append(Messages.GREEN).append(">\n");
                }
                sb.append("<gray>Ends in</gray> <white>").append(timeLeft(l.expiresAt)).append("</white>");
                body.add(Dialogs.text(sb.toString()));
                // shulker contents inspection
                if (l.item.getType().name().contains("SHULKER_BOX") && l.item.getItemMeta() instanceof BlockStateMeta meta
                    && meta.getBlockState() instanceof ShulkerBox box) {
                    StringBuilder contents = new StringBuilder("<" + Messages.CYAN + ">Shulker contents:</" + Messages.CYAN + ">\n");
                    boolean any = false;
                    for (ItemStack content : box.getInventory().getContents()) {
                        if (content != null && content.getType() != Material.AIR) {
                            contents.append("<gray>- ").append(ClaimService.describe(content)).append("</gray>\n");
                            any = true;
                        }
                    }
                    if (!any) contents.append("<gray>Empty</gray>");
                    body.add(Dialogs.text(contents.toString()));
                }
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                List<DialogInput> inputs = new ArrayList<>();
                List<ActionButton> buttons = new ArrayList<>();
                boolean mine = l.seller.equals(p.getUniqueId());
                if (l.isBid) {
                    inputs.add(DialogInput.text("bid", Messages.mm("<gray>Your bid ($) — min " + Messages.money(minNextBid(l)) + "</gray>"))
                        .width(Dialogs.WIDE).maxLength(24).build());
                    if (!mine) {
                        buttons.add(d.button(p, Messages.mm("<" + Messages.CYAN + "><bold>Place bid</bold></" + Messages.CYAN + ">"),
                            Messages.mm("<gray>Escrowed immediately; outbid bidders are refunded</gray>"), Dialogs.W, (pl, v) -> {
                                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                                placeBid(pl, l, v.getText("bid"), search, category, sort, page);
                            }));
                    }
                } else if (!mine) {
                    buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Buy now — " + Messages.money(l.priceCents) + "</bold></" + Messages.GREEN + ">"),
                        Messages.mm("<gray>Delivered to your inventory (overflow to /claim)</gray>"), Dialogs.W, (pl, v) -> {
                            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                            buyNow(pl, l, search, category, sort, page);
                        }));
                }
                if (mine) {
                    buttons.add(d.button(p, Messages.mm("<" + Messages.RED + ">Cancel listing</" + Messages.RED + ">"),
                        Messages.mm("<gray>Item (and any winning bid) returns via /claim/balance</gray>"), Dialogs.W, (pl, v) -> {
                            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                            cancelListing(pl, l, () -> openMine(pl, null));
                        }));
                }
                buttons.add(d.button(p, Messages.mm("<gray>← Back to listings</gray>"), null, Dialogs.W,
                    (pl, v) -> openBrowse(pl, search, category, sort, page, null)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>" + ClaimService.pretty(l.item.getType()) + "</bold></" + Messages.PINK + ">"),
                    body, inputs, buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    private long minNextBid(Listing l) {
        long current = Math.max(l.highestBid, l.priceCents);
        long increment = Math.max(100L, (long) Math.ceil(current * plugin.cfg().ahMinIncrementPercent / 100.0));
        return current + increment;
    }

    private void buyNow(Player p, Listing l, String search, String category, String sort, int page) {
        UUID buyer = p.getUniqueId();
        plugin.async(() -> {
            boolean debited = plugin.economy().debit(buyer, l.priceCents, "ah_buy", String.valueOf(l.id));
            if (!debited) {
                plugin.onPlayer(p, () -> {
                    String msg = "You need " + Messages.money(l.priceCents) + " for this listing.";
                    plugin.dialogues().error(p, msg);
                    openDetail(p, l.id, search, category, sort, page, msg);
                });
                return;
            }
            boolean won = markStatus(l.id, "sold");
            if (!won) {
                plugin.economy().credit(buyer, l.priceCents, "ah_buy_refund", String.valueOf(l.id));
                plugin.onPlayer(p, () -> {
                    plugin.dialogues().error(p, "Someone bought it first — refunded.");
                    openDetail(p, l.id, search, category, sort, page, "Someone bought it first — refunded.");
                });
                return;
            }
            plugin.economy().credit(l.seller, l.priceCents, "ah_sale", String.valueOf(l.id));
            plugin.redis().publish("ah_sold", l.id + " " + p.getName());
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                ClaimService.giveOrVault(plugin, p, l.item);
                p.closeDialog();
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                Messages.send(p, "<" + Messages.GREEN + ">Purchased " + ClaimService.describe(l.item) + " for " + Messages.money(l.priceCents) + ".</" + Messages.GREEN + ">");
                Player seller = Bukkit.getPlayer(l.seller);
                if (seller != null && seller.isOnline()) {
                    Messages.actionBar(seller, "<" + Messages.GREEN + ">Sold " + ClaimService.describe(l.item) + " for " + Messages.money(l.priceCents) + "</" + Messages.GREEN + ">");
                }
            });
        });
    }

    private void placeBid(Player p, Listing l, String bidText, String search, String category, String sort, int page) {
        long bid;
        try {
            bid = Messages.parseMoney(bidText == null ? "" : bidText);
        } catch (IllegalArgumentException e) {
            plugin.dialogues().error(p, e.getMessage());
            openDetail(p, l.id, search, category, sort, page, e.getMessage());
            return;
        }
        long min = minNextBid(l);
        if (bid < min) {
            String msg = "Minimum bid is " + Messages.money(min) + ".";
            plugin.dialogues().error(p, msg);
            openDetail(p, l.id, search, category, sort, page, msg);
            return;
        }
        UUID bidder = p.getUniqueId();
        plugin.async(() -> {
            boolean debited = plugin.economy().debit(bidder, bid, "ah_bid", String.valueOf(l.id));
            if (!debited) {
                plugin.onPlayer(p, () -> {
                    String msg = "Not enough money for that bid.";
                    plugin.dialogues().error(p, msg);
                    openDetail(p, l.id, search, category, sort, page, msg);
                });
                return;
            }
            BidOutcome outcome = placeBidTx(l.id, bid, bidder);
            if (!outcome.success()) {
                plugin.economy().credit(bidder, bid, "ah_bid_refund", String.valueOf(l.id));
                plugin.onPlayer(p, () -> {
                    String msg = "Your bid was too low or the auction ended — refunded.";
                    plugin.dialogues().error(p, msg);
                    openDetail(p, l.id, search, category, sort, page, msg);
                });
                return;
            }
            if (outcome.previousBidder() != null && !outcome.previousBidder().equals(bidder) && outcome.previousBid() > 0) {
                plugin.economy().credit(outcome.previousBidder(), outcome.previousBid(), "ah_outbid_refund", String.valueOf(l.id));
                Player prev = Bukkit.getPlayer(outcome.previousBidder());
                if (prev != null && prev.isOnline()) {
                    plugin.onPlayer(prev, () -> Messages.actionBar(prev, "<" + Messages.CYAN + ">You were outbid on an auction — refunded to your balance.</" + Messages.CYAN + ">"));
                }
            }
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.4f);
                Messages.send(p, "<" + Messages.CYAN + ">Bid placed: " + Messages.money(bid) + "</" + Messages.CYAN + "<gray> (escrowed until the auction ends).</gray>");
                openDetail(p, l.id, search, category, sort, page, null);
            });
        });
    }

    /** Cancels an active listing: item to the seller's vault, winning bid refunded. */
    private void cancelListing(Player p, Listing l, Runnable after) {
        plugin.async(() -> {
            Listing fresh = fetchOne(l.id);
            if (fresh == null || !"active".equals(fresh.status)) {
                plugin.onPlayer(p, after);
                return;
            }
            if (markStatus(l.id, "cancelled")) {
                plugin.claims().addAsync(l.seller, "ah_cancelled", fresh.item);
                if (fresh.isBid && fresh.highestBidder != null && fresh.highestBid > 0) {
                    plugin.economy().credit(fresh.highestBidder, fresh.highestBid, "ah_cancel_refund", String.valueOf(l.id));
                }
                plugin.onPlayer(p, () -> {
                    if (!p.isOnline()) return;
                    Messages.send(p, "<gray>Listing cancelled — the item is in your <white>/claim</white> vault.</gray>");
                    after.run();
                });
            } else {
                plugin.onPlayer(p, after);
            }
        });
    }

    public void openCreate(Player p, String error, Long previewNetCents) {
        Dialogs d = plugin.dialogues().dialogs();
        ItemStack held = p.getInventory().getItemInMainHand();
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        StringBuilder sb = new StringBuilder();
        if (held == null || held.getType() == Material.AIR) sb.append("<gray>Hold the item to list in your main hand, then reopen this screen.</gray>");
        else sb.append("<gray>Listing</gray> <white>").append(ClaimService.describe(held)).append("</white>\n");
        sb.append("<gray>Fee: <white>").append(plugin.cfg().ahFeePercent).append("%</white> of the sale price, taken now. Net on sale is price minus fee.</gray>");
        if (previewNetCents != null) sb.append("\n<").append(Messages.GREEN).append(">Net earnings preview: ").append(Messages.money(previewNetCents)).append("</").append(Messages.GREEN).append(">");
        body.add(Dialogs.text(sb.toString()));

        List<SingleOptionDialogInput.OptionEntry> durations = new ArrayList<>();
        for (String h : DURATIONS) durations.add(SingleOptionDialogInput.OptionEntry.create(h, Messages.mm("<white>" + h + " hours</white>"), h.equals("24")));
        List<SingleOptionDialogInput.OptionEntry> types = List.of(
            SingleOptionDialogInput.OptionEntry.create("bin", Messages.mm("<white>Buy it now</white>"), true),
            SingleOptionDialogInput.OptionEntry.create("auction", Messages.mm("<white>Timed auction (price = starting bid)</white>"), false));
        List<DialogInput> inputs = List.of(
            DialogInput.text("price", Messages.mm("<gray>Price ($) — buy-now price or starting bid</gray>")).width(Dialogs.WIDE).maxLength(24).build(),
            DialogInput.singleOption("duration", Messages.mm("<gray>Duration</gray>"), durations).width(Dialogs.WIDE).build(),
            DialogInput.singleOption("type", Messages.mm("<gray>Listing type</gray>"), types).width(Dialogs.WIDE).build());
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, Messages.mm("<white>Preview net earnings</white>"), null, Dialogs.W, (pl, v) -> {
            try {
                long price = Messages.parseMoney(v.getText("price"));
                long fee = (long) Math.ceil(price * plugin.cfg().ahFeePercent / 100.0);
                openCreate(pl, null, price - fee);
            } catch (IllegalArgumentException e) {
                plugin.dialogues().error(pl, e.getMessage());
                openCreate(pl, e.getMessage(), null);
            }
        }));
        buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Create listing</bold></" + Messages.GREEN + ">"), null, Dialogs.W, (pl, v) -> {
            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
            long price;
            try {
                price = Messages.parseMoney(v.getText("price"));
                if (price <= 0) throw new IllegalArgumentException("Price must be positive.");
            } catch (IllegalArgumentException e) {
                plugin.dialogues().error(pl, e.getMessage());
                openCreate(pl, e.getMessage(), null);
                return;
            }
            int hours = 24;
            try { hours = Integer.parseInt(v.getText("duration")); } catch (Exception ignored) {}
            boolean isBid = "auction".equals(v.getText("type"));
            createListing(pl, price, hours, isBid, err -> {
                if (!pl.isOnline()) return;
                if (err == null) {
                    pl.closeDialog();
                    pl.playSound(pl.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                    Messages.send(pl, "<" + Messages.GREEN + ">Listing created for " + Messages.money(price) + ".</" + Messages.GREEN + ">");
                    openHub(pl);
                } else {
                    plugin.dialogues().error(pl, err);
                    openCreate(pl, err, null);
                }
            });
        }));
        buttons.add(d.button(p, Messages.mm("<gray>← AH home</gray>"), null, Dialogs.W, (pl, v) -> openHub(pl)));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Create listing</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    public void openMine(Player p, String error) {
        plugin.async(() -> {
            List<Listing> mine = query("SELECT * FROM auction_listings WHERE seller_uuid = ? AND status = 'active' ORDER BY created_at DESC LIMIT 50", ps -> {
                try { ps.setString(1, p.getUniqueId().toString()); } catch (SQLException e) { throw new RuntimeException(e); }
            });
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                body.add(Dialogs.text(mine.isEmpty() ? "<gray>You have no active listings.</gray>" : "<gray>Your active listings — click one to view or cancel it.</gray>"));
                UUID token = plugin.dialogues().freshToken(p.getUniqueId());
                List<ActionButton> buttons = new ArrayList<>();
                for (Listing l : mine) {
                    buttons.add(d.button(p, Messages.mm("<white>" + ClaimService.describe(l.item) + "</white>"),
                        Messages.mm("<gray>" + (l.isBid ? "Auction · bid " + Messages.moneyCompact(Math.max(l.highestBid, l.priceCents)) : "BIN " + Messages.moneyCompact(l.priceCents)) + " · ends in " + timeLeft(l.expiresAt) + "</gray>"),
                        Dialogs.W, (pl, v) -> openDetail(pl, l.id, "", "all", "newest", 0, null)));
                    buttons.add(d.button(p, Messages.mm("<" + Messages.RED + ">Cancel</" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> {
                        if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                        cancelListing(pl, l, () -> openMine(pl, null));
                    }));
                }
                buttons.add(d.button(p, Messages.mm("<gray>← AH home</gray>"), null, Dialogs.W, (pl, v) -> openHub(pl)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>My listings</bold></" + Messages.PINK + ">"), body,
                    List.<DialogInput>of(), buttons, 2, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    public void startTasks() {
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> plugin.async(this::sweepExpired), 1200L, 1200L);
    }
}
