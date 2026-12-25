package net.donutsmp.core.shop;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Catalog;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import net.donutsmp.core.economy.ClaimService;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Server Shop (dialogue-driven categories/items/purchase with live totals) and the sell side:
 * /sell dialogue with per-item inclusion toggles, /sellall, and /worth.
 * Prices come from shop.yml; balances move only through EconomyService's atomic ledger transactions.
 */
public final class ShopService {
    private static final int PAGE_SIZE = 12;
    private static final long MAX_QTY = 2304;

    private final DonutSMPCore plugin;

    public ShopService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    /** Pure helper (unit-tested): line total for a purchase/sale. */
    public static long totalCents(long unitCents, long qty) {
        return Math.multiplyExact(unitCents, qty);
    }

    /** Sell multiplier: config base × team bonus × Sell Wand bonus. Reads inventory — call on the player thread. */
    public double sellMultiplier(Player p) {
        double mult = plugin.cfg().shopSellMultiplier;
        mult *= plugin.teams().sellBonusMultiplier(p);
        if (hasSellWand(p)) mult *= 1.10;
        return mult;
    }

    private boolean hasSellWand(Player p) {
        for (ItemStack item : p.getInventory().getStorageContents()) {
            if (item != null && item.getType() == Material.BLAZE_ROD && item.hasItemMeta()) {
                ItemMeta meta = item.getItemMeta();
                if (meta.displayName() != null && Messages.plain(meta.displayName()).toLowerCase().contains("sell wand")) return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- shop dialogues

    public void openShop(Player p) {
        Dialogs d = plugin.dialogues().dialogs();
        var me = plugin.economy().account(p.getUniqueId());
        List<DialogBody> body = List.of(Dialogs.text(
            "<gray>Balance</gray> <" + Messages.GREEN + ">" + Messages.money(me == null ? 0 : me.balanceCents) + "</" + Messages.GREEN + ">"
                + " <gray>·</gray> <" + Messages.CYAN + ">" + Messages.shards(me == null ? 0 : me.shards) + " shards</" + Messages.CYAN + ">\n"
                + "<gray>Pick a category. Sell unwanted gear with</gray> <white>/sell</white><gray>.</gray>"));
        List<ActionButton> buttons = new ArrayList<>();
        for (String cat : plugin.catalog().categories().keySet()) {
            buttons.add(d.button(p, Messages.mm("<white>" + Catalog.categoryName(cat) + "</white>"),
                Messages.mm("<gray>" + plugin.catalog().inCategory(cat).size() + " items</gray>"), Dialogs.W,
                (pl, v) -> openCategory(pl, cat, 0, null)));
        }
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Server Shop</bold></" + Messages.PINK + ">"), body,
            List.<DialogInput>of(), buttons, 2, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    public void openCategory(Player p, String category, int page, String error) {
        Dialogs d = plugin.dialogues().dialogs();
        List<Catalog.ShopItem> items = plugin.catalog().inCategory(category);
        int pages = Math.max(1, (items.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int pg = Math.max(0, Math.min(page, pages - 1));
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        body.add(Dialogs.text("<gray>" + Catalog.categoryName(category) + " — page " + (pg + 1) + "/" + pages + "</gray>"));
        List<ActionButton> buttons = new ArrayList<>();
        for (int i = pg * PAGE_SIZE; i < Math.min(items.size(), (pg + 1) * PAGE_SIZE); i++) {
            Catalog.ShopItem item = items.get(i);
            buttons.add(d.button(p, Messages.mm("<white>" + ClaimService.pretty(item.material()) + "</white>"),
                Messages.mm("<gray>Buy</gray> <" + Messages.GREEN + ">" + Messages.money(item.buyCents()) + "</" + Messages.GREEN + ">"
                    + (item.sellCents() > 0 ? " <gray>· Sell</gray> <" + Messages.GREEN + ">" + Messages.money(item.sellCents()) + "</" + Messages.GREEN + ">" : " <gray>· Shop won't buy</gray>")),
                Dialogs.W, (pl, v) -> openPurchase(pl, item, null, null)));
        }
        if (pg > 0) buttons.add(d.button(p, Messages.mm("<gray>← Previous</gray>"), null, Dialogs.W, (pl, v) -> openCategory(pl, category, pg - 1, null)));
        if (pg < pages - 1) buttons.add(d.button(p, Messages.mm("<gray>Next →</gray>"), null, Dialogs.W, (pl, v) -> openCategory(pl, category, pg + 1, null)));
        buttons.add(d.button(p, Messages.mm("<gray>← Categories</gray>"), null, Dialogs.W, (pl, v) -> openShop(pl)));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>" + Catalog.categoryName(category) + "</bold></" + Messages.PINK + ">"), body,
            List.<DialogInput>of(), buttons, 2, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    public void openPurchase(Player p, Catalog.ShopItem item, Long previewCents, String error) {
        Dialogs d = plugin.dialogues().dialogs();
        var me = plugin.economy().account(p.getUniqueId());
        long bal = me == null ? 0 : me.balanceCents;
        int space = inventorySpace(p, item.material());
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        StringBuilder text = new StringBuilder();
        text.append("<white><bold>").append(ClaimService.pretty(item.material())).append("</bold></white>\n");
        text.append("<gray>Unit price</gray> <").append(Messages.GREEN).append(">").append(Messages.money(item.buyCents())).append("</").append(Messages.GREEN).append(">\n");
        if (item.sellCents() > 0) text.append("<gray>Sell-back</gray> <").append(Messages.GREEN).append(">").append(Messages.money(item.sellCents())).append("</").append(Messages.GREEN).append(">\n");
        text.append("<gray>Your balance</gray> <").append(Messages.GREEN).append(">").append(Messages.money(bal)).append("</").append(Messages.GREEN)
            .append(" <gray>· fit in inventory:</gray> <white>").append(space).append("</white>");
        if (previewCents != null) text.append("\n<").append(Messages.CYAN).append(">Preview total: ").append(Messages.money(previewCents)).append("</").append(Messages.CYAN).append(">");
        body.add(Dialogs.text(text.toString()));
        List<DialogInput> inputs = List.of(DialogInput.text("qty", Messages.mm("<gray>Quantity (1–2304)</gray>"))
            .width(Dialogs.WIDE).maxLength(8).initial("1").build());
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, Messages.mm("<white>Preview total</white>"), null, Dialogs.W, (pl, v) -> {
            long qty = parseQty(v.getText("qty"), -1);
            if (qty < 0) { plugin.dialogues().error(pl, "Quantity must be 1–2304."); openPurchase(pl, item, null, "Quantity must be 1–2304."); return; }
            openPurchase(pl, item, totalCents(item.buyCents(), qty), null);
        }));
        buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Buy x1</bold></" + Messages.GREEN + ">"), null, Dialogs.W,
            (pl, v) -> buy(pl, item, 1, token)));
        buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Buy x16</bold></" + Messages.GREEN + ">"), null, Dialogs.W,
            (pl, v) -> buy(pl, item, 16, token)));
        buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Buy x64</bold></" + Messages.GREEN + ">"), null, Dialogs.W,
            (pl, v) -> buy(pl, item, 64, token)));
        buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Buy typed quantity</bold></" + Messages.GREEN + ">"), null, Dialogs.W,
            (pl, v) -> buy(pl, item, parseQty(v.getText("qty"), -1), token)));
        buttons.add(d.button(p, Messages.mm("<white>Fill inventory</white>"), Messages.mm("<gray>As many as fit (overflow goes to /claim)</gray>"), Dialogs.W,
            (pl, v) -> buy(pl, item, Math.max(0, inventorySpace(pl, item.material())), token)));
        buttons.add(d.button(p, Messages.mm("<gray>← Back</gray>"), null, Dialogs.W, (pl, v) -> openCategory(pl, item.category(), 0, null)));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Buy " + ClaimService.pretty(item.material()) + "</bold></" + Messages.PINK + ">"),
            body, inputs, buttons, 2, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    private void buy(Player p, Catalog.ShopItem item, long qty, UUID token) {
        if (!plugin.dialogues().consume(p.getUniqueId(), token)) {
            plugin.dialogues().error(p, "This dialog has expired.");
            openPurchase(p, item, null, "Dialog expired — please review and buy again.");
            return;
        }
        if (qty <= 0 || qty > MAX_QTY) {
            plugin.dialogues().error(p, "Quantity must be 1–2304.");
            openPurchase(p, item, null, "Quantity must be 1–2304.");
            return;
        }
        long total;
        try {
            total = totalCents(item.buyCents(), qty);
        } catch (ArithmeticException e) {
            plugin.dialogues().error(p, "Total overflow.");
            return;
        }
        UUID id = p.getUniqueId();
        plugin.async(() -> {
            boolean ok = plugin.economy().debit(id, total, "shop_buy", item.material().name());
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                if (!ok) {
                    var me = plugin.economy().account(id);
                    String msg = "Not enough money: need " + Messages.money(total) + ", you have " + Messages.money(me == null ? 0 : me.balanceCents) + ".";
                    plugin.dialogues().error(p, msg);
                    openPurchase(p, item, null, msg);
                    return;
                }
                // success: deliver on the player thread (overflow -> claim vault)
                long remaining = qty;
                int maxStack = Math.max(1, item.material().getMaxStackSize());
                while (remaining > 0) {
                    int amount = (int) Math.min(maxStack, remaining);
                    remaining -= amount;
                    ClaimService.giveOrVault(plugin, p, Catalog.buildStack(item.material(), item.spawnerType(), amount));
                }
                p.closeDialog();
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                Messages.send(p, "<" + Messages.GREEN + ">Bought " + qty + "× " + ClaimService.pretty(item.material()) + " for " + Messages.money(total) + "</" + Messages.GREEN + ">");
            });
        });
    }

    private long parseQty(String text, long fallback) {
        if (text == null) return fallback;
        try {
            long qty = Messages.parseWhole(text);
            return qty >= 1 && qty <= MAX_QTY ? qty : -1;
        } catch (IllegalArgumentException e) {
            return -1;
        }
    }

    /** How many of a material fit in the storage inventory (empty slots + partial similar stacks), capped at 2304. */
    static int inventorySpace(Player p, Material material) {
        int maxStack = Math.max(1, material.getMaxStackSize());
        long space = 0;
        for (ItemStack item : p.getInventory().getStorageContents()) {
            if (item == null || item.getType() == Material.AIR) space += maxStack;
            else if (item.getType() == material && item.getAmount() < maxStack) space += (maxStack - item.getAmount());
        }
        return (int) Math.min(MAX_QTY, space);
    }

    // ---------------------------------------------------------------- selling

    private record Sellable(Material material, long count, long unitCents) {}

    /** Sellable storage contents on the player thread. Filled shulker boxes are protected. */
    private List<Sellable> sellables(Player p) {
        Map<Material, Long> counts = new LinkedHashMap<>();
        for (ItemStack item : p.getInventory().getStorageContents()) {
            if (item == null || item.getType() == Material.AIR) continue;
            long price = plugin.catalog().sellPrice(item.getType());
            if (price <= 0) continue;
            if (isFilledShulker(item)) continue;
            counts.merge(item.getType(), (long) item.getAmount(), Long::sum);
        }
        List<Sellable> out = new ArrayList<>();
        counts.forEach((m, c) -> out.add(new Sellable(m, c, plugin.catalog().sellPrice(m))));
        return out;
    }

    private boolean isFilledShulker(ItemStack item) {
        if (!item.getType().name().contains("SHULKER_BOX")) return false;
        if (item.getItemMeta() instanceof BlockStateMeta meta && meta.getBlockState() instanceof org.bukkit.block.ShulkerBox box) {
            for (ItemStack content : box.getInventory().getContents()) {
                if (content != null && content.getType() != Material.AIR) return true;
            }
        }
        return false;
    }

    private long sellValueCents(List<Sellable> sellables, double multiplier) {
        double total = 0;
        for (Sellable s : sellables) total += (double) s.count() * (double) s.unitCents();
        total *= multiplier;
        return Math.round(total);
    }

    public void openSell(Player p) {
        List<Sellable> sellables = sellables(p);
        Dialogs d = plugin.dialogues().dialogs();
        double mult = sellMultiplier(p);
        long total = sellValueCents(sellables, mult);
        List<DialogBody> body = new ArrayList<>();
        if (sellables.isEmpty()) {
            body.add(Dialogs.text("<gray>Nothing sellable in your inventory. The shop buys back items with a sell price in /shop.</gray>"));
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append("<gray>Total</gray> <").append(Messages.GREEN).append(">").append(Messages.money(total)).append("</").append(Messages.GREEN)
                .append(" <gray>(multiplier ×").append(String.format(java.util.Locale.US, "%.2f", mult)).append(")</gray>\n");
            for (Sellable s : sellables) {
                sb.append("<white>").append(ClaimService.pretty(s.material())).append("</white> <gray>×").append(s.count())
                    .append(" @ ").append(Messages.money(s.unitCents())).append("</gray>\n");
            }
            sb.append("<gray>Toggle items off to keep them. Filled shulker boxes are never sold.</gray>");
            body.add(Dialogs.text(sb.toString()));
        }
        List<DialogInput> inputs = new ArrayList<>();
        int shown = Math.min(10, sellables.size());
        for (int i = 0; i < shown; i++) {
            Sellable s = sellables.get(i);
            inputs.add(DialogInput.bool("m" + i, Messages.mm("<white>Sell " + ClaimService.pretty(s.material()) + " ×" + s.count() + "</white>")).initial(true).build());
        }
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = new ArrayList<>();
        if (!sellables.isEmpty()) {
            buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Sell selected</bold></" + Messages.GREEN + ">"), null, Dialogs.W, (pl, v) -> {
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                List<Material> keep = new ArrayList<>();
                for (int i = 0; i < shown; i++) {
                    if (!Boolean.TRUE.equals(v.getBoolean("m" + i))) keep.add(sellables.get(i).material());
                }
                doSell(pl, keep);
            }));
        }
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Sell items</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    /** Removes sellable stacks (except kept materials) on the player thread, then credits atomically off-thread. */
    private void doSell(Player p, List<Material> keepMaterials) {
        List<Sellable> current = sellables(p);
        List<Sellable> toSell = new ArrayList<>();
        for (Sellable s : current) if (!keepMaterials.contains(s.material())) toSell.add(s);
        if (toSell.isEmpty()) {
            plugin.dialogues().error(p, "Nothing selected to sell.");
            return;
        }
        double mult = sellMultiplier(p);
        long total = sellValueCents(toSell, mult);
        Map<Material, Long> want = new LinkedHashMap<>();
        for (Sellable s : toSell) want.put(s.material(), s.count());
        List<ItemStack> removed = new ArrayList<>();
        ItemStack[] storage = p.getInventory().getStorageContents();
        for (int i = 0; i < storage.length; i++) {
            ItemStack item = storage[i];
            if (item == null || item.getType() == Material.AIR) continue;
            Long remainingWant = want.get(item.getType());
            if (remainingWant == null || remainingWant <= 0) continue;
            if (isFilledShulker(item)) continue;
            int take = (int) Math.min(item.getAmount(), remainingWant);
            ItemStack taken = item.clone();
            taken.setAmount(take);
            removed.add(taken);
            int left = item.getAmount() - take;
            storage[i] = left <= 0 ? null : item.clone();
            if (left > 0) storage[i].setAmount(left);
            want.put(item.getType(), remainingWant - take);
        }
        p.getInventory().setStorageContents(storage);
        UUID id = p.getUniqueId();
        plugin.async(() -> {
            boolean ok = plugin.economy().credit(id, total, "shop_sell", null);
            if (!ok) {
                plugin.onPlayer(p, () -> {
                    if (!p.isOnline()) return;
                    for (ItemStack item : removed) ClaimService.giveOrVault(plugin, p, item);
                    Messages.send(p, "<" + Messages.RED + ">Sale failed — items returned to you.</" + Messages.RED + ">");
                });
            }
        });
        p.closeDialog();
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
        Messages.send(p, "<" + Messages.GREEN + ">Sold items for " + Messages.money(total) + "</" + Messages.GREEN + "><gray> (×" + String.format(java.util.Locale.US, "%.2f", mult) + ").</gray>");
    }

    public void sellAllCommand(Player p) {
        List<Sellable> sellables = sellables(p);
        if (sellables.isEmpty()) {
            Messages.send(p, "<" + Messages.RED + ">Nothing sellable in your inventory.</" + Messages.RED + ">");
            return;
        }
        double mult = sellMultiplier(p);
        long total = sellValueCents(sellables, mult);
        long threshold = plugin.cfg().sellAllConfirmThresholdCents;
        if (threshold > 0 && total >= threshold) {
            Dialogs d = plugin.dialogues().dialogs();
            UUID token = plugin.dialogues().freshToken(p.getUniqueId());
            List<DialogBody> body = List.of(Dialogs.text("<gray>You are about to sell everything sellable for</gray> <" + Messages.GREEN + ">" + Messages.money(total) + "</" + Messages.GREEN + "><gray>.</gray>"));
            List<ActionButton> buttons = List.of(d.button(p, Messages.mm("<" + Messages.GREEN + "><bold>Confirm sell all</bold></" + Messages.GREEN + ">"), null, Dialogs.W, (pl, v) -> {
                if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "This dialog has expired."); return; }
                doSell(pl, List.of());
            }));
            var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Sell all?</bold></" + Messages.PINK + ">"), body, List.<DialogInput>of(), buttons, 1, d.close(p));
            plugin.dialogues().open(p, dialog);
            return;
        }
        doSell(p, List.of());
    }

    public void worthCommand(Player p) {
        double mult = sellMultiplier(p);
        ItemStack held = p.getInventory().getItemInMainHand();
        long heldValue = 0;
        String heldName = "nothing";
        if (held != null && held.getType() != Material.AIR) {
            heldName = ClaimService.pretty(held.getType()) + " ×" + held.getAmount();
            long price = plugin.catalog().sellPrice(held.getType());
            heldValue = Math.round(price * held.getAmount() * mult);
        }
        long inventoryValue = sellValueCents(sellables(p), mult);
        Messages.send(p, "<" + Messages.PINK + "><bold>Worth</bold></" + Messages.PINK + ">");
        Messages.send(p, "<gray>Held (</gray><white>" + heldName + "</white><gray>):</gray> <" + Messages.GREEN + ">" + Messages.money(heldValue) + "</" + Messages.GREEN + ">");
        Messages.send(p, "<gray>Whole inventory:</gray> <" + Messages.GREEN + ">" + Messages.money(inventoryValue) + "</" + Messages.GREEN + "> <gray>(×" + String.format(java.util.Locale.US, "%.2f", mult) + ")</gray>");
    }
}
