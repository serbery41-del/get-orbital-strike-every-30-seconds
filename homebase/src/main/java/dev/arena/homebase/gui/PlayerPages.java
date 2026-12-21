package dev.arena.homebase.gui;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.core.*;
import dev.arena.homebase.modes.Mode;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Read-only pages for players: /kit rules and per-mode Bans pages. Only player-facing text: no config keys,
 * thresholds, staff tools or anti-cheat details.
 */
public final class PlayerPages {
    private final HomebasePlugin hb;
    public PlayerPages(HomebasePlugin hb) { this.hb = hb; }

    private static Component txt(String s, TextColor c) { return Component.text(s, c); }

    public void kit(CommandSender s, String[] a) throws Exception {
        String sub = a.length == 0 ? "rules" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "rules" -> {
                if (s instanceof Player p) p.showDialog(rulesDialog(p.getUniqueId()));
                else for (String line : rulesText()) s.sendMessage(line);
            }
            case "save", "give", "list", "delete" -> {
                if (!s.hasPermission("homebase.admin")) throw new IllegalStateException("Kits are managed by admins. Try /kit rules.");
                kitsAdmin(s, sub, Arrays.copyOfRange(a, 1, a.length));
            }
            default -> throw new IllegalArgumentException("Try /kit rules");
        }
    }

    private void kitsAdmin(CommandSender s, String sub, String[] a) {
        switch (sub) {
            case "list" -> Ui.info(s, "Kits: " + (hb.store.keys("kits").isEmpty() ? "none" : String.join(", ", hb.store.keys("kits"))));
            case "save" -> {
                if (a.length < 1) throw new IllegalArgumentException("/kit save <name>");
                Player p = Ui.player(s);
                hb.store.set("kits." + a[0].toLowerCase(Locale.ROOT), Arrays.asList(p.getInventory().getContents()));
                Ui.ok(s, "Saved kit " + a[0] + " from your inventory.");
            }
            case "delete" -> {
                if (a.length < 1) throw new IllegalArgumentException("/kit delete <name>");
                hb.store.set("kits." + a[0].toLowerCase(Locale.ROOT), null);
                Ui.ok(s, "Deleted kit " + a[0]);
            }
            case "give" -> {
                if (a.length < 1) throw new IllegalArgumentException("/kit give <name> [player]");
                Object raw = hb.store.get("kits." + a[0].toLowerCase(Locale.ROOT));
                if (!(raw instanceof List<?> list)) throw new IllegalArgumentException("No kit called " + a[0]);
                Player target = a.length > 1 ? Ui.online(a[1]) : Ui.player(s);
                int given = 0;
                for (Object o : list) if (o instanceof ItemStack i && !i.getType().isAir() && !hb.bans.banned(i.getType())) {
                    target.getInventory().addItem(i.clone()).values().forEach(left -> target.getWorld().dropItem(target.getLocation(), left));
                    given++;
                }
                Ui.ok(s, "Gave kit " + a[0] + " (" + given + " stacks; banned items skipped) to " + target.getName());
            }
            default -> {}
        }
    }

    public List<String> rulesText() {
        List<String> out = new ArrayList<>();
        out.add("Server rules:");
        for (String r : hb.getConfig().getStringList("rules")) out.add(" - " + r);
        for (Mode m : hb.resolver.modes()) out.add(m.feature().name + ": " + m.rules());
        out.add("Banned items: " + bannedList(null));
        return out;
    }

    private String bannedList(String onlyReason) {
        List<String> names = new ArrayList<>();
        for (Map.Entry<Material, List<String>> e : hb.bans.view().entrySet())
            if (onlyReason == null || e.getValue().contains(onlyReason)) names.add(Bans.pretty(e.getKey()));
        Collections.sort(names);
        return names.isEmpty() ? "none" : String.join(", ", names);
    }

    private ActionButton nav(UUID viewer, String label, java.util.function.Consumer<Player> go) {
        return ActionButton.create(txt(label, Ui.WHITE), null, 200, DialogAction.customClick((v, audience) -> {
            if (audience instanceof Player p && p.getUniqueId().equals(viewer)) Bukkit.getScheduler().runTask(hb, () -> { if (p.isOnline()) go.accept(p); });
        }, ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(30)).build()));
    }

    private Dialog build(Component title, List<DialogBody> body, List<ActionButton> buttons) {
        return Dialog.create(b -> b.empty()
            .base(DialogBase.builder(title).canCloseWithEscape(true).pause(false).afterAction(DialogBase.DialogAfterAction.CLOSE).body(body).build())
            .type(DialogType.multiAction(buttons).columns(2).exitAction(ActionButton.create(txt("✕ Close", Ui.GREY), null, 120, null)).build()));
    }

    public Dialog rulesDialog(UUID viewer) {
        TextColor accent = hb.panel.accent();
        List<DialogBody> body = new ArrayList<>();
        for (String r : hb.getConfig().getStringList("rules")) body.add(DialogBody.plainMessage(txt("• " + r, Ui.WHITE), 400));
        List<Mode> modes = hb.resolver.modes();
        if (!modes.isEmpty()) {
            body.add(DialogBody.plainMessage(txt("Game modes on this server", accent), 400));
            for (Mode m : modes) body.add(DialogBody.plainMessage(txt(m.feature().name, Ui.mode(m.feature().id)).append(txt(" · " + m.rules(), Ui.GREY)), 400));
        }
        body.add(DialogBody.plainMessage(txt("Banned items: ", accent).append(txt(bannedList(null), Ui.GREY)), 400));
        List<ActionButton> buttons = new ArrayList<>();
        for (Mode m : modes) buttons.add(nav(viewer, m.feature().name + " bans ›", p -> p.showDialog(modeBans(p.getUniqueId(), m))));
        buttons.add(nav(viewer, "All bans ›", p -> p.showDialog(allBans(p.getUniqueId()))));
        return build(txt("Server Rules", accent).decorate(TextDecoration.BOLD), body, buttons);
    }

    private Dialog modeBans(UUID viewer, Mode m) {
        TextColor c = Ui.mode(m.feature().id);
        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(txt(m.rules(), Ui.GREY), 400));
        body.add(DialogBody.plainMessage(txt("Banned because of " + m.feature().name + ": ", c).append(txt(bannedList(m.feature().name), Ui.WHITE)), 400));
        body.add(DialogBody.plainMessage(txt("Banned everywhere: ", c).append(txt(bannedList(null), Ui.GREY)), 400));
        return build(txt(m.feature().name + " · Bans", c).decorate(TextDecoration.BOLD), body, List.of(nav(viewer, "‹ Rules", p -> p.showDialog(rulesDialog(p.getUniqueId())))));
    }

    private Dialog allBans(UUID viewer) {
        List<DialogBody> body = new ArrayList<>();
        if (hb.bans.view().isEmpty()) body.add(DialogBody.plainMessage(txt("Nothing is banned.", Ui.GREY), 400));
        for (Map.Entry<Material, List<String>> e : new TreeMap<>(hb.bans.view()).entrySet())
            body.add(DialogBody.plainMessage(txt(Bans.pretty(e.getKey()), Ui.WHITE).append(txt(" · " + String.join(", ", new LinkedHashSet<>(e.getValue())), Ui.DIM)), 400));
        return build(txt("Banned items", hb.panel.accent()).decorate(TextDecoration.BOLD), body, List.of(nav(viewer, "‹ Rules", p -> p.showDialog(rulesDialog(p.getUniqueId())))));
    }
}
