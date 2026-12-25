package net.donutsmp.core.admin;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.donutsmp.core.DonutSMPCore;
import net.donutsmp.core.config.Messages;
import net.donutsmp.core.dialogue.Dialogs;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

/** Admin tools: economy grants, ledger audit, freeze, vanish, and a simple automated dupe-alert monitor. */
public final class AdminService implements Listener {
    private final DonutSMPCore plugin;
    private final Set<UUID> frozen = ConcurrentHashMap.newKeySet();
    private final Set<UUID> vanished = ConcurrentHashMap.newKeySet();
    /** material -> (player -> timestamp of first large-amount interact) for dupe heuristics */
    private final Map<String, Long> watchFirstSeen = new ConcurrentHashMap<>();

    public AdminService(DonutSMPCore plugin) {
        this.plugin = plugin;
    }

    public boolean isFrozen(UUID id) { return frozen.contains(id); }
    public boolean isVanished(UUID id) { return vanished.contains(id); }

    public void openEco(Player p, String error) {
        Dialogs d = plugin.dialogues().dialogs();
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
        body.add(Dialogs.text("<gray>Adjust balances. Every change is written to the audit ledger with your name attached.</gray>"));
        List<DialogInput> inputs = List.of(
            DialogInput.text("player", Messages.mm("<gray>Player name</gray>")).width(Dialogs.WIDE).maxLength(16).build(),
            DialogInput.text("amount", Messages.mm("<gray>Amount ($) — negative removes</gray>")).width(Dialogs.WIDE).maxLength(24).build());
        UUID token = plugin.dialogues().freshToken(p.getUniqueId());
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, Messages.mm("<" + Messages.GREEN + ">Add money</" + Messages.GREEN + ">"), null, Dialogs.W, (pl, v) -> {
            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
            adjust(pl, v, 1);
        }));
        buttons.add(d.button(p, Messages.mm("<" + Messages.RED + ">Remove money</" + Messages.RED + ">"), null, Dialogs.W, (pl, v) -> {
            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
            adjust(pl, v, -1);
        }));
        buttons.add(d.button(p, Messages.mm("<white>Set balance</white>"), null, Dialogs.W, (pl, v) -> {
            if (!plugin.dialogues().consume(pl.getUniqueId(), token)) { plugin.dialogues().error(pl, "Expired."); return; }
            String name = v.getText("player") == null ? "" : v.getText("player").trim();
            long amount;
            try { amount = Messages.parseMoney(v.getText("amount")); if (amount < 0) throw new IllegalArgumentException("Amount can't be negative."); }
            catch (IllegalArgumentException e) { plugin.dialogues().error(pl, e.getMessage()); openEco(pl, e.getMessage()); return; }
            plugin.async(() -> {
                UUID target = plugin.economy().findUuidByName(name);
                if (target == null) { plugin.onPlayer(pl, () -> openEco(pl, "Player not found.")); return; }
                plugin.economy().setBalance(target, amount, "admin_set", pl.getName());
                plugin.onPlayer(pl, () -> openEco(pl, null));
            });
        }));
        buttons.add(d.button(p, Messages.mm("<white>Audit ledger</white>"), null, Dialogs.W, (pl, v) -> openAudit(pl, null, 0)));
        buttons.add(d.button(p, Messages.mm("<white>Inspect a player</white>"), null, Dialogs.W, (pl, v) -> {
            String name = v.getText("player") == null ? "" : v.getText("player").trim();
            if (name.isEmpty()) { plugin.dialogues().error(pl, "Enter a player name first."); return; }
            plugin.async(() -> {
                UUID target = plugin.economy().findUuidByName(name);
                plugin.onPlayer(pl, () -> {
                    if (target == null) { plugin.dialogues().error(pl, "Player not found."); return; }
                    plugin.leaderboards().openProfile(pl, target);
                });
            });
        }));
        var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Admin eco</bold></" + Messages.PINK + ">"), body, inputs, buttons, 1, d.close(p));
        plugin.dialogues().open(p, dialog);
    }

    private void adjust(Player admin, Object view, int sign) {
        io.papermc.paper.registry.data.dialog.input.DialogInput input = null;
        java.util.function.Function<String, String> get = key -> {
            if (view instanceof io.papermc.paper.registry.data.dialog.input.DialogInput) return null;
            try {
                java.lang.reflect.Method m = view.getClass().getMethod("getText", String.class);
                Object r = m.invoke(view, key);
                return r == null ? "" : r.toString();
            } catch (ReflectiveOperationException e) {
                return "";
            }
        };
        String name = get.apply("player").trim();
        long amount;
        try { amount = Math.abs(Messages.parseMoney(get.apply("amount"))); if (amount <= 0) throw new IllegalArgumentException("Amount must be positive."); }
        catch (IllegalArgumentException e) { plugin.dialogues().error(admin, e.getMessage()); return; }
        plugin.async(() -> {
            UUID target = plugin.economy().findUuidByName(name);
            if (target == null) { plugin.onPlayer(admin, () -> plugin.dialogues().error(admin, "Player not found.")); return; }
            boolean ok = sign > 0
                ? plugin.economy().credit(target, amount, "admin_grant", admin.getName())
                : plugin.economy().debit(target, amount, "admin_remove", admin.getName());
            plugin.onPlayer(admin, () -> {
                if (ok) openEco(admin, null);
                else plugin.dialogues().error(admin, "That player doesn't have enough money.");
            });
        });
    }

    public void openAudit(Player p, String error, int page) {
        plugin.async(() -> {
            List<String> lines = new ArrayList<>();
            try {
                lines = plugin.db().tx(c -> {
                    List<String> out = new ArrayList<>();
                    try (PreparedStatement ps = c.prepareStatement(
                        "SELECT created_at, actor_uuid, type, amount, balance_after, reference/note FROM economy_ledger ORDER BY id DESC LIMIT 25 OFFSET ?")) {
                        ps.setInt(1, page * 25);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                out.add("<gray>[" + rs.getLong(1) + "]</gray> <white>" + rs.getString(3) + "</white> "
                                    + (rs.getLong(4) >= 0 ? "<" + Messages.GREEN + ">" : "<" + Messages.RED + ">") + Messages.moneyCompact(Math.abs(rs.getLong(4)))
                                    + "</" + Messages.GREEN + "> <gray>bal →</gray> <white>" + Messages.moneyCompact(rs.getLong(5)) + "</white>"
                                    + (rs.getString(2) != null ? " <gray>by</gray> <white>" + plugin.economy().uuidName(UUID.fromString(rs.getString(2))) + "</white>" : ""));
                            }
                        }
                    }
                    return out;
                });
            } catch (SQLException e) {
                plugin.getLogger().warning("Audit query failed: " + e.getMessage());
            }
            List<String> linesFinal = lines;
            plugin.onPlayer(p, () -> {
                if (!p.isOnline()) return;
                Dialogs d = plugin.dialogues().dialogs();
                List<DialogBody> body = new ArrayList<>();
                if (error != null) body.add(Dialogs.text("<" + Messages.RED + "><bold>" + error + "</bold></" + Messages.RED + ">"));
                body.add(Dialogs.text(linesFinal.isEmpty() ? "<gray>No ledger entries.</gray>" : String.join("\n", linesFinal)));
                List<ActionButton> buttons = new ArrayList<>();
                if (page > 0) buttons.add(d.button(p, Messages.mm("<gray>← Newer</gray>"), null, Dialogs.W, (pl, v) -> openAudit(pl, null, page - 1)));
                buttons.add(d.button(p, Messages.mm("<gray>Older →</gray>"), null, Dialogs.W, (pl, v) -> openAudit(pl, null, page + 1)));
                buttons.add(d.button(p, Messages.mm("<gray>← Eco panel</gray>"), null, Dialogs.W, (pl, v) -> openEco(pl, null)));
                var dialog = d.multi(Messages.mm("<" + Messages.PINK + "><bold>Audit ledger</bold></" + Messages.PINK + ">"), body,
                    List.of(), buttons, 1, d.close(p));
                plugin.dialogues().open(p, dialog);
            });
        });
    }

    public void toggleFreeze(Player admin, String nameArg) {
        plugin.async(() -> {
            UUID target = plugin.economy().findUuidByName(nameArg);
            plugin.onPlayer(admin, () -> {
                if (target == null) { plugin.dialogues().error(admin, "Player not found."); return; }
                boolean nowFrozen;
                synchronized (frozen) {
                    if (frozen.contains(target)) { frozen.remove(target); nowFrozen = false; }
                    else { frozen.add(target); nowFrozen = true; }
                }
                Player tp = Bukkit.getPlayer(target);
                if (tp != null && tp.isOnline()) {
                    Messages.send(tp, nowFrozen ? "<" + Messages.RED + "><bold>You have been frozen by staff.</bold></" + Messages.RED + ">" : "<" + Messages.GREEN + ">You have been unfrozen.</" + Messages.GREEN + ">");
                }
                Messages.send(admin, "<gray>" + nameArg + (nowFrozen ? " frozen." : " unfrozen.") + "</gray>");
            });
        });
    }

    public void toggleVanish(Player admin, String nameArg) {
        Player target = Bukkit.getPlayerExact(nameArg == null ? admin.getName() : nameArg);
        if (target == null) {
            plugin.dialogues().error(admin, "Player not online: " + nameArg);
            return;
        }
        boolean nowVanished;
        synchronized (vanished) {
            if (vanished.contains(target.getUniqueId())) { vanished.remove(target.getUniqueId()); nowVanished = false; }
            else { vanished.add(target.getUniqueId()); nowVanished = true; }
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (nowVanished) online.hidePlayer(plugin, target);
            else online.showPlayer(plugin, target);
        }
        Messages.send(admin, nowVanished ? "<gray>Vanished (" + target.getName() + ").</gray>" : "<gray>Unvanished (" + target.getName() + ").</gray>");
    }

    @EventHandler
    public void onFrozenMove(org.bukkit.event.player.PlayerMoveEvent e) {
        if (isFrozen(e.getPlayer().getUniqueId()) && e.hasChangedBlock()) e.setCancelled(true);
    }

    @EventHandler
    public void onFrozenInteract(PlayerInteractEvent e) {
        if (isFrozen(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    // ---- dupe monitor ----------------------------------------------------

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        watch(e.getPlayer(), e.getItemDrop().getItemStack());
    }

    @EventHandler
    public void onPickup(org.bukkit.event.entity.EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p) watch(p, e.getItem().getItemStack());
    }

    private void watch(Player p, ItemStack stack) {
        if (stack == null || stack.getAmount() < 64) return;
        String previous = p.getUniqueId() + ":" + stack.getType().name();
        long now = System.currentTimeMillis();
        Long first = watchFirstSeen.putIfAbsent(previous, now);
        if (first != null && now - first < 10_000) {
            // unusually fast bulk interactions with full stacks — silently log for staff review
            plugin.getLogger().warning("[DupeWatch] " + p.getName() + " bulk-interacted " + stack.getType() + " x" + stack.getAmount() + " rapidly");
            watchFirstSeen.remove(previous, first);
        }
    }

    @SuppressWarnings("unused")
    private Material unusedMaterial() { return null; }
}
