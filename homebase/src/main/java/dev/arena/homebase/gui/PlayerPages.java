package dev.arena.homebase.gui;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.core.*;
import dev.arena.homebase.kits.KitLibrary;
import dev.arena.homebase.kits.KitMods;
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
 * Pages for players: /kit rules, per-mode Bans pages and the /kits menu. Only player-facing text: no config keys,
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
            case "list" -> {
                if (s.hasPermission("homebase.admin")) Ui.info(s, "Kits (" + hb.kits.count() + "): " + String.join(", ", hb.kits.names()));
                else Ui.info(s, "Kits you can take: " + (claims() == null || claimable(Ui.player(s)).isEmpty() ? "none" : String.join(", ", claimable(Ui.player(s)))));
            }
            case "preview" -> {
                if (a.length < 2) throw new IllegalArgumentException("/kit preview <name>");
                Player p = Ui.player(s);
                String name = KitLibrary.clean(a[1]);
                if (p.hasPermission("homebase.admin")) { hb.panel.kit(p, name, null); return; }
                if (!claimable(p).contains(name)) throw new IllegalArgumentException("You can't take that kit. /kits shows the ones you can.");
                p.showDialog(kitPreview(p.getUniqueId(), name));
            }
            case "save", "give", "delete" -> {
                if (!s.hasPermission("homebase.admin")) throw new IllegalStateException("Kits are managed by admins. Try /kits.");
                kitsAdmin(s, sub, Arrays.copyOfRange(a, 1, a.length));
            }
            default -> {
                Player p = Ui.player(s);
                KitMods.Kits k = claims();
                if (k == null) throw new IllegalArgumentException(p.hasPermission("homebase.admin") ? "Turn on Kits › Kits for /kit <name>. Try /kit rules." : "Try /kit rules");
                k.claim(p, sub);
            }
        }
    }

    private KitMods.Kits claims() { return hb.modules.get("kits", KitMods.Kits.class); }
    private List<String> claimable(Player p) { KitMods.Kits k = claims(); return k == null ? List.of() : k.claimable(p); }

    private void kitsAdmin(CommandSender s, String sub, String[] a) {
        switch (sub) {
            case "save" -> {
                if (a.length < 1) throw new IllegalArgumentException("/kit save <name>");
                Player p = Ui.player(s);
                String name = KitLibrary.clean(a[0]);
                hb.kits.save(name, p);
                Ui.ok(s, "Saved kit " + name + " from your inventory and ender chest.");
            }
            case "delete" -> {
                if (a.length < 1) throw new IllegalArgumentException("/kit delete <name>");
                String name = KitLibrary.clean(a[0]);
                if (!hb.kits.isCustom(name)) throw new IllegalArgumentException(hb.kits.exists(name) ? name + " is a bundled kit; hide all bundled kits in Kits › Kits instead." : "No kit called " + name);
                hb.kits.delete(name);
                Ui.ok(s, "Deleted kit " + name);
            }
            case "give" -> {
                if (a.length < 1) throw new IllegalArgumentException("/kit give <name> [player] [replace]");
                String name = KitLibrary.clean(a[0]);
                KitLibrary.Kit k = hb.kits.load(name);
                if (k == null) throw new IllegalArgumentException("No kit called " + name);
                Player target = a.length > 1 ? Ui.online(a[1]) : Ui.player(s);
                boolean replace = a.length > 2 && a[2].equalsIgnoreCase("replace");
                int[] r = hb.kits.apply(target, k, replace, replace);
                Ui.ok(s, "Gave kit " + name + " (" + r[0] + " stacks" + (r[1] > 0 ? ", " + r[1] + " banned skipped" : "") + ") to " + target.getName());
            }
            default -> {}
        }
    }

    // ---------- player kit menu ----------
    public void kitsMenu(Player p) { p.showDialog(kitsMenuDialog(p.getUniqueId(), p)); }

    private Dialog kitsMenuDialog(UUID viewer, Player p) {
        TextColor accent = hb.panel.accent();
        List<DialogBody> body = new ArrayList<>();
        List<String> list = claimable(p);
        body.add(DialogBody.plainMessage(txt(list.isEmpty() ? "There are no kits you can take right now." : "Pick a kit to see what's inside.", Ui.GREY), 400));
        List<ActionButton> buttons = new ArrayList<>();
        KitMods.Kits k = claims();
        for (String name : list.subList(0, Math.min(40, list.size()))) {
            KitLibrary.Kit kit = hb.kits.load(name);
            long left = k == null ? 0 : k.left(p, name);
            Component label = hb.panel.icon(kit == null ? "BUNDLE" : kit.firstPicture().getType().name(), "▣", accent).append(txt("  " + name, Ui.WHITE));
            if (left > 0) label = label.append(txt("  " + Parse.human(left * 1000), Ui.DIM));
            buttons.add(nav(viewer, label, pl -> pl.showDialog(kitPreview(pl.getUniqueId(), name))));
        }
        return build(hb.panel.icon("BUNDLE", "▣", accent).append(txt(" Kits", accent).decorate(TextDecoration.BOLD)), body, buttons);
    }

    private Dialog kitPreview(UUID viewer, String name) {
        TextColor accent = hb.panel.accent();
        KitLibrary.Kit kit = hb.kits.load(name);
        List<DialogBody> body = new ArrayList<>();
        if (kit == null) body.add(DialogBody.plainMessage(txt("That kit is missing.", Ui.BAD), 400));
        else body.addAll(KitPreview.body(kit, hb.panel.pictures()));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(nav(viewer, txt("✔ Take this kit", Ui.ON), pl -> {
            KitMods.Kits k = claims();
            try { if (k == null) throw new IllegalStateException("Kits are turned off."); k.claim(pl, name); pl.closeDialog(); }
            catch (IllegalArgumentException | IllegalStateException e) { pl.sendMessage(txt(e.getMessage(), Ui.BAD)); }
        }));
        buttons.add(nav(viewer, txt("‹ All kits", Ui.WHITE), this::kitsMenu));
        return build(txt(name, accent).decorate(TextDecoration.BOLD), body, buttons);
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

    private ActionButton nav(UUID viewer, String label, java.util.function.Consumer<Player> go) { return nav(viewer, txt(label, Ui.WHITE), go); }
    private ActionButton nav(UUID viewer, Component label, java.util.function.Consumer<Player> go) {
        return ActionButton.create(label, null, 200, DialogAction.customClick((v, audience) -> {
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
