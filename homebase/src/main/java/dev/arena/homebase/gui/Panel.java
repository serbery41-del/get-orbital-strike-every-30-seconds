package dev.arena.homebase.gui;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.core.*;
import dev.arena.homebase.modes.Mode;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.entity.Player;

/**
 * The admin panel (native Paper dialogs). Layout mirrors the reference: a left sidebar (logo, Home, categories with
 * counts, locked Bosses) and a right column of rows with descriptions, a search box on top and a close button.
 */
public final class Panel {
    public static final int SIDE_W = 116, ROW_W = 300;
    @FunctionalInterface public interface Click { void run(Player p, DialogResponseView view) throws Exception; }
    public record Extra(String label, String tooltip, Click click) {}

    private final HomebasePlugin hb;
    private final Map<String, List<Extra>> extras = new HashMap<>();

    public Panel(HomebasePlugin hb) {
        this.hb = hb;
        extra("world_edit", "Give me a wand", "Wooden axe: left-click = pos1, right-click = pos2", (p, v) -> p.performCommand("/wand"));
        extra("schematics", "Load Null Capital", "Loads the bundled Null Capital.litematic into your clipboard", (p, v) -> p.performCommand("/schem load null_capital"));
        extra("gamerules", "Edit gamerules ›", "Every gamerule for this world on one page", (p, v) -> gamerules(p, null));
        extra("pregen", "Pregen this world ›", "Starts pregeneration with the default radius", (p, v) -> p.performCommand("homebase pregen " + p.getWorld().getName()));
        extra("bots", "Spawn a hard spear bot", "Appears where you stand", (p, v) -> p.performCommand("bot spawn spear hard"));
        extra("bots", "Remove all bots", "Despawns every bot", (p, v) -> p.performCommand("bot remove all"));
        extra("bot_armies", "Mixed army of 10 here", "Scaled down automatically if the server is busy", (p, v) -> p.performCommand("bot army 10 mixed normal red"));
        extra("broken_worlds", "Go to the Far Lands", "Creates the world the first time", (p, v) -> p.performCommand("homebase worlds go farlands"));
        extra("broken_worlds", "Go to the Shattered world", "Creates the world the first time", (p, v) -> p.performCommand("homebase worlds go shattered"));
        extra("broken_worlds", "Go to the Null world", "Creates the world the first time", (p, v) -> p.performCommand("homebase worlds go null"));
        extra("backups", "Back up now", "Zips plugins/Homebase (and worlds if switched on)", (p, v) -> p.performCommand("homebase backup"));
        extra("lag_report", "Show lag report", "Printed in chat", (p, v) -> p.performCommand("homebase lag"));
        for (String mode : List.of("strength", "bliss", "unstable", "glitch", "infuse", "lifesteal", "ranked", "trim", "level"))
            extra(mode, "Stacking rules ›", "How this mode combines with the others", (p, v) -> feature(p, FeatureRegistry.STACKING, null));
    }

    private void extra(String id, String label, String tip, Click c) { extras.computeIfAbsent(id, k -> new ArrayList<>()).add(new Extra(label, tip, c)); }

    // ---------- look ----------
    public TextColor accent() { return Ui.ACCENTS.getOrDefault(hb.getConfig().getString("menu.accent", "purple"), Ui.ACCENTS.get("purple")); }
    private TextColor colour(Feature f) {
        return f.cat == Feature.Cat.PLUGINS && hb.getConfig().getBoolean("menu.mode_colours", true) && !f.id.equals("stacking") ? Ui.mode(f.id) : accent();
    }
    private static Component txt(String s, TextColor c) { return Component.text(s, c); }

    // ---------- plumbing ----------
    private ActionButton button(UUID viewer, Component label, Component tooltip, int width, Click click) {
        if (click == null) return ActionButton.create(label, tooltip, width, null);
        DialogAction action = DialogAction.customClick((view, audience) -> {
            if (!(audience instanceof Player p) || viewer == null || !p.getUniqueId().equals(viewer)) return;
            Bukkit.getScheduler().runTask(hb, () -> {
                if (!p.isOnline()) return;
                if (!p.hasPermission("homebase.admin")) { p.closeDialog(); return; }
                try { click.run(p, view); }
                catch (IllegalArgumentException | IllegalStateException e) { home(p, txt(e.getMessage() == null ? "Invalid input" : e.getMessage(), Ui.BAD)); }
                catch (Exception e) { hb.getLogger().warning("Panel action failed: " + e); home(p, txt("That didn't work; see the server log.", Ui.BAD)); }
            });
        }, ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(30)).build());
        return ActionButton.create(label, tooltip, width, action);
    }
    private ActionButton blank(int width) { return ActionButton.create(Component.empty(), null, width, null); }

    /** Row like the reference: icon, white title, grey description, chevron. */
    private ActionButton row(UUID viewer, String icon, String title, String desc, TextColor iconColour, Click click) {
        Component label = txt(icon + "  ", iconColour).append(txt(title, Ui.WHITE));
        if (desc != null && !desc.isEmpty()) label = label.append(txt("  " + desc, Ui.DIM));
        if (click != null) label = label.append(txt("  ›", Ui.GREY));
        return button(viewer, label, desc == null ? null : txt(desc, Ui.GREY), ROW_W, click);
    }

    private List<ActionButton> sidebar(UUID viewer, String selected) {
        TextColor a = accent();
        List<ActionButton> out = new ArrayList<>();
        out.add(button(viewer, txt("⌂ ", a).append(txt("Homebase", Ui.WHITE).decorate(TextDecoration.BOLD)), txt("Home", Ui.GREY), SIDE_W, (p, v) -> home(p, null)));
        out.add(side(viewer, "⌂", "Home", null, selected.equals("home"), (p, v) -> home(p, null)));
        for (Feature.Cat c : Feature.Cat.values()) {
            if (c == Feature.Cat.BOSSES) continue;
            out.add(side(viewer, c.icon, c.label, hb.registry.in(c).size(), selected.equals(c.name()), (p, v) -> category(p, c, null)));
        }
        out.add(button(viewer, txt("☠ Bosses ", Ui.SOON).append(txt("[locked]", Ui.SOON)), txt("Locked · Coming soon", Ui.GREY), SIDE_W,
            (p, v) -> category(p, Feature.Cat.BOSSES, null)));
        return out;
    }
    private ActionButton side(UUID viewer, String icon, String label, Integer count, boolean selected, Click c) {
        TextColor a = accent();
        Component l = txt(selected ? "▍" : " ", a).append(txt(icon + " ", selected ? a : Ui.GREY)).append(txt(label, selected ? a : Ui.WHITE));
        if (count != null) l = l.append(txt("  " + count, Ui.DIM));
        return button(viewer, l, null, SIDE_W, c);
    }

    private Dialog dialog(Component title, List<DialogBody> body, List<DialogInput> inputs, List<ActionButton> left, List<ActionButton> right) {
        List<ActionButton> grid = new ArrayList<>();
        int rows = Math.max(left.size(), right.size());
        for (int n = 0; n < rows; n++) {
            grid.add(n < left.size() ? left.get(n) : blank(SIDE_W));
            grid.add(n < right.size() ? right.get(n) : blank(ROW_W));
        }
        ActionButton close = ActionButton.create(txt("✕", Ui.GREY), txt("Close", Ui.GREY), 40, null);
        return Dialog.create(b -> b.empty()
            .base(DialogBase.builder(title).canCloseWithEscape(true).pause(false)
                .afterAction(DialogBase.DialogAfterAction.WAIT_FOR_RESPONSE).body(body).inputs(inputs).build())
            .type(DialogType.multiAction(grid).columns(2).exitAction(close).build()));
    }

    private List<DialogBody> header(String subtitle, Component toast) {
        List<DialogBody> body = new ArrayList<>();
        if (toast != null) body.add(DialogBody.plainMessage(toast, 420));
        body.add(DialogBody.plainMessage(txt(subtitle, Ui.GREY), 420));
        return body;
    }

    private String subtitle() {
        return "Homebase " + HomebasePlugin.VERSION + " · " + hb.enabledCount() + " of " + hb.registry.size() + " features on · TPS " + Ui.tps();
    }

    // ---------- favourites ----------
    private List<String> favs(UUID id) { return hb.store.getList("favorites." + id); }
    private void toggleFav(UUID id, String fid) {
        List<String> l = favs(id);
        if (!l.remove(fid)) l.add(fid);
        hb.store.set("favorites." + id, l);
    }

    // ---------- pages ----------
    public void home(Player p) { home(p, null); }
    public void home(Player p, Component toast) { p.showDialog(homeDialog(p.getUniqueId(), toast)); }

    public Dialog homeDialog(UUID viewer, Component toast) {
        TextColor a = accent();
        List<ActionButton> right = new ArrayList<>();
        right.add(row(viewer, "⌕", "Search features", "type above, then click", a, (p, v) -> {
            String q = v.getText("search");
            if (q == null || q.isBlank()) { home(p, txt("Type something in the search box first.", Ui.WARN)); return; }
            search(p, q);
        }));
        right.add(row(viewer, "⌂", "Homebase " + HomebasePlugin.VERSION, "Everything your server needs, all in one homebase.", a, (p, v) -> about(p)));
        right.add(row(viewer, "✎", "Menu Look", "menu colours, SMP items' pictures, menu position", a, (p, v) -> menuLook(p, null)));
        right.add(row(viewer, "☆", "Add favorites", "star features or settings", a, (p, v) -> favorites(p)));
        List<String> favs = viewer == null ? List.of() : favs(viewer);
        if (favs.isEmpty()) right.add(ActionButton.create(txt("      No favorites yet", Ui.DIM), null, ROW_W, null));
        for (String id : favs) {
            Feature f = hb.registry.get(id);
            if (f != null) right.add(row(viewer, "★", f.name, status(f), Ui.WARN, (p, v) -> feature(p, f, null)));
        }
        right.add(row(viewer, "◎", "Look up", "a player's trust list, cooldowns, SMP-mode state", a, (p, v) -> lookup(p, null)));
        right.add(row(viewer, "?", "Help", "/homebase · this panel", a, (p, v) -> help(p)));
        right.add(row(viewer, "⟳", "Reload", "re-read config.yml after a hand edit", a, (p, v) -> { hb.reloadAll(); home(p, txt("Reloaded config.yml.", Ui.ON)); }));
        List<DialogInput> inputs = List.of(DialogInput.text("search", txt("⌕ Search features", Ui.GREY)).width(ROW_W + SIDE_W).maxLength(64).build());
        return dialog(txt("Home", Ui.WHITE).decorate(TextDecoration.BOLD), header(subtitle(), toast), inputs, sidebar(viewer, "home"), right);
    }

    private String status(Feature f) {
        if (!f.implemented()) return "Coming soon";
        return hb.modules.running(f.id) ? "On" : "Off";
    }
    private String glyph(Feature f) { return !f.implemented() ? "◌" : hb.modules.running(f.id) ? "●" : "○"; }
    private TextColor glyphColour(Feature f) { return !f.implemented() ? Ui.SOON : hb.modules.running(f.id) ? Ui.ON : Ui.OFF; }

    public void category(Player p, Feature.Cat c, Component toast) { p.showDialog(categoryDialog(p.getUniqueId(), c, toast)); }

    public Dialog categoryDialog(UUID viewer, Feature.Cat c, Component toast) {
        List<Feature> list = hb.registry.in(c);
        long on = list.stream().filter(f -> hb.modules.running(f.id)).count();
        long built = list.stream().filter(Feature::implemented).count();
        List<ActionButton> right = new ArrayList<>();
        if (c == Feature.Cat.PLUGINS)
            right.add(row(viewer, "⚖", "Stacking rules", "how SMP modes combine", accent(), (p, v) -> feature(p, FeatureRegistry.STACKING, null)));
        for (Feature f : list) {
            Component label = txt(glyph(f) + "  ", glyphColour(f)).append(txt(f.name, f.implemented() ? (c == Feature.Cat.PLUGINS ? colour(f) : Ui.WHITE) : Ui.SOON));
            label = label.append(txt("  " + (f.implemented() ? f.description : "Coming soon"), Ui.DIM)).append(txt("  ›", Ui.GREY));
            right.add(button(viewer, label, txt(f.description + (f.implemented() ? "" : " · Coming soon"), Ui.GREY), ROW_W, (p, v) -> feature(p, f, null)));
        }
        String sub = c == Feature.Cat.BOSSES ? "Bosses are locked · Coming soon in a later version"
            : on + " of " + list.size() + " on · " + built + " built · " + (list.size() - built) + " coming soon";
        return dialog(txt(c.icon + " " + c.label, c == Feature.Cat.BOSSES ? Ui.SOON : Ui.WHITE).decorate(TextDecoration.BOLD), header(sub, toast), List.of(), sidebar(viewer, c.name()), right);
    }

    public void feature(Player p, Feature f, Component toast) { p.showDialog(featureDialog(p.getUniqueId(), f, toast)); }

    public Dialog featureDialog(UUID viewer, Feature f, Component toast) {
        TextColor col = colour(f);
        boolean stacking = f == FeatureRegistry.STACKING;
        List<DialogBody> body = new ArrayList<>();
        if (toast != null) body.add(DialogBody.plainMessage(toast, 420));
        body.add(DialogBody.plainMessage(txt(f.description, Ui.GREY), 420));
        if (!f.implemented() && !stacking) {
            body.add(DialogBody.plainMessage(txt(f.locked() ? "Locked · Coming soon. Not built yet, so it has no switch." : "Coming soon. Not built yet, so it has no switch.", Ui.WARN), 420));
        } else if (!stacking) {
            boolean on = hb.modules.running(f.id);
            body.add(DialogBody.plainMessage(txt(on ? "● On" : "○ Off", on ? Ui.ON : Ui.OFF), 420));
        }
        if (f.cat == Feature.Cat.PLUGINS) {
            Set<String> ids = new LinkedHashSet<>(hb.resolver.ids());
            if (!stacking) ids.add(f.id);
            body.add(DialogBody.plainMessage(txt("Stacking with: " + (ids.isEmpty() ? "nothing" : String.join(", ", ids)), col), 420));
            for (String n : dev.arena.homebase.modes.Stacking.notes(ids, hb.settings.s(FeatureRegistry.STACKING, "health_owner"),
                hb.settings.i(FeatureRegistry.STACKING, "max_damage_percent"), hb.settings.b(FeatureRegistry.STACKING, "snowball_guard")))
                body.add(DialogBody.plainMessage(txt("• " + n, Ui.GREY), 420));
        }
        List<DialogInput> inputs = new ArrayList<>();
        if (f.implemented()) inputs.add(DialogInput.bool("enabled", txt("Enabled", col)).initial(hb.modules.running(f.id)).build());
        if (f.implemented() || stacking) for (Feature.Setting s : f.settings) inputs.add(input(f, s, col));
        List<ActionButton> right = new ArrayList<>();
        if (f.implemented() || stacking) right.add(row(viewer, "✔", "Save", "apply these settings now", Ui.ON, (p, v) -> save(p, f, v)));
        boolean fav = viewer != null && favs(viewer).contains(f.id);
        right.add(row(viewer, fav ? "★" : "☆", fav ? "Unfavourite" : "Favourite", fav ? "remove from Home" : "pin to Home", Ui.WARN, (p, v) -> { toggleFav(p.getUniqueId(), f.id); feature(p, f, null); }));
        if (hb.modules.running(f.id) || stacking) for (Extra e : extras.getOrDefault(f.id, List.of()))
            right.add(row(viewer, "➤", e.label(), e.tooltip(), col, (p, v) -> { e.click().run(p, v); if (!e.label().endsWith("›")) feature(p, f, txt("Done: " + e.label(), Ui.ON)); }));
        if (f.cat == Feature.Cat.PLUGINS && hb.modules.running(f.id)) {
            for (String g : hb.givers.keySet()) if (g.startsWith(f.id + "_"))
                right.add(row(viewer, "✚", "Give " + g.substring(f.id.length() + 1).replace('_', ' '), "into your inventory", col, (p, v) -> { p.performCommand("homebase give " + g); feature(p, f, txt("Given.", Ui.ON)); }));
        }
        right.add(row(viewer, "‹", "Back", f.cat.label, Ui.GREY, (p, v) -> category(p, f.cat, null)));
        return dialog(txt(f.cat.label + " › ", Ui.GREY).append(txt(f.name, col).decorate(TextDecoration.BOLD)), body, inputs, sidebar(viewer, f.cat.name()), right);
    }

    private DialogInput input(Feature f, Feature.Setting s, TextColor col) {
        Component label = txt(s.label(), Ui.WHITE);
        return switch (s.kind()) {
            case BOOL -> DialogInput.bool(s.key(), label).initial(hb.settings.b(f, s.key())).build();
            case INT -> (s.max() - s.min()) <= 600
                ? DialogInput.numberRange(s.key(), label, s.min(), s.max()).width(ROW_W).step(1f).initial((float) hb.settings.i(f, s.key())).build()
                : DialogInput.text(s.key(), label).width(ROW_W).maxLength(12).initial(String.valueOf(hb.settings.i(f, s.key()))).build();
            case CHOICE -> {
                String cur = hb.settings.s(f, s.key());
                List<SingleOptionDialogInput.OptionEntry> opts = new ArrayList<>();
                for (String o : s.options()) opts.add(SingleOptionDialogInput.OptionEntry.create(o, txt(o, Ui.WHITE), o.equals(cur)));
                yield DialogInput.singleOption(s.key(), label, opts).width(ROW_W).build();
            }
            case TEXT -> DialogInput.text(s.key(), label).width(ROW_W + SIDE_W).maxLength(1024).initial(hb.settings.s(f, s.key())).build();
        };
    }

    private void save(Player p, Feature f, DialogResponseView v) {
        for (Feature.Setting s : f.settings) {
            Object value = switch (s.kind()) {
                case BOOL -> v.getBoolean(s.key());
                case INT -> {
                    Float fl = v.getFloat(s.key());
                    yield fl != null ? HomebasePlugin.coerce(s, String.valueOf(fl)) : v.getText(s.key()) == null ? null : HomebasePlugin.coerce(s, v.getText(s.key()));
                }
                case CHOICE, TEXT -> v.getText(s.key());
            };
            if (value != null) hb.settings.set(f, s.key(), value);
        }
        Boolean on = f.implemented() ? v.getBoolean("enabled") : null;
        if (on != null) hb.settings.setEnabled(f, on);
        hb.settings.save();
        if (f == FeatureRegistry.STACKING) hb.resolver.refresh(); else hb.modules.apply(f);
        hb.onModulesChanged();
        feature(p, f, txt("Saved · " + f.name + (f.implemented() ? " is " + (hb.modules.running(f.id) ? "on" : "off") : ""), Ui.ON));
    }

    private void search(Player p, String q) {
        UUID viewer = p.getUniqueId();
        List<ActionButton> right = new ArrayList<>();
        List<Feature> found = hb.registry.search(q);
        for (Feature f : found)
            right.add(button(viewer, txt(glyph(f) + "  ", glyphColour(f)).append(txt(f.name, Ui.WHITE)).append(txt("  " + f.cat.label + " · " + status(f), Ui.DIM)).append(txt("  ›", Ui.GREY)),
                txt(f.description, Ui.GREY), ROW_W, (pl, v) -> feature(pl, f, null)));
        if (right.isEmpty()) right.add(ActionButton.create(txt("      Nothing matches \"" + q + "\"", Ui.DIM), null, ROW_W, null));
        right.add(row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> home(pl, null)));
        List<DialogInput> inputs = List.of(DialogInput.text("search", txt("⌕ Search features", Ui.GREY)).width(ROW_W + SIDE_W).maxLength(64).initial(q).build());
        right.add(0, row(viewer, "⌕", "Search again", "edit the box above", accent(), (pl, v) -> { String n = v.getText("search"); if (n == null || n.isBlank()) home(pl, null); else search(pl, n); }));
        p.showDialog(dialog(txt("Search", Ui.WHITE).decorate(TextDecoration.BOLD), header(found.size() + " result(s) for \"" + q + "\"", null), inputs, sidebar(viewer, "home"), right));
    }

    private void about(Player p) {
        UUID viewer = p.getUniqueId();
        List<DialogBody> body = header(subtitle(), null);
        for (Feature.Cat c : Feature.Cat.values()) {
            List<Feature> l = hb.registry.in(c);
            body.add(DialogBody.plainMessage(txt(c.icon + " " + c.label + ": " + l.stream().filter(f -> hb.modules.running(f.id)).count() + " on / "
                + l.stream().filter(Feature::implemented).count() + " built / " + l.size() + " total", Ui.GREY), 420));
        }
        body.add(DialogBody.plainMessage(txt("SMP modes on: " + (hb.resolver.ids().isEmpty() ? "none" : String.join(", ", hb.resolver.ids())), Ui.GREY), 420));
        body.add(DialogBody.plainMessage(txt("Bots: " + hb.bots.count() + " · edits running: " + hb.edits.active() + " · MSPT " + String.format(Locale.ROOT, "%.1f", Bukkit.getAverageTickTime()), Ui.GREY), 420));
        body.add(DialogBody.plainMessage(txt("Storage: plugins/Homebase (config.yml, data.yml, logs, backups). No licence checks, no network calls, no slot limits.", Ui.DIM), 420));
        p.showDialog(dialog(txt("Homebase " + HomebasePlugin.VERSION, accent()).decorate(TextDecoration.BOLD), body, List.of(), sidebar(viewer, "home"),
            List.of(row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> home(pl, null)))));
    }

    private void menuLook(Player p, Component toast) {
        UUID viewer = p.getUniqueId();
        String cur = hb.getConfig().getString("menu.accent", "purple");
        List<SingleOptionDialogInput.OptionEntry> opts = new ArrayList<>();
        Ui.ACCENTS.forEach((name, col) -> opts.add(SingleOptionDialogInput.OptionEntry.create(name, txt(name, col), name.equals(cur))));
        List<DialogInput> inputs = List.of(
            DialogInput.singleOption("accent", txt("Menu colour", Ui.WHITE), opts).width(ROW_W).build(),
            DialogInput.bool("mode_colours", txt("SMP pages use each mode's colour", Ui.WHITE)).initial(hb.getConfig().getBoolean("menu.mode_colours", true)).build());
        List<DialogBody> body = header("Menu colours, SMP items' pictures, menu position", toast);
        body.add(DialogBody.plainMessage(txt("SMP items' pictures: Coming soon (needs a resource pack).", Ui.SOON), 420));
        body.add(DialogBody.plainMessage(txt("Menu position: Coming soon. Minecraft always centres dialogs.", Ui.SOON), 420));
        List<ActionButton> right = List.of(
            row(viewer, "✔", "Save", "apply menu colour", Ui.ON, (pl, v) -> {
                String a = v.getText("accent");
                if (a != null && Ui.ACCENTS.containsKey(a)) hb.getConfig().set("menu.accent", a);
                Boolean mc = v.getBoolean("mode_colours");
                if (mc != null) hb.getConfig().set("menu.mode_colours", mc);
                hb.settings.save();
                menuLook(pl, txt("Saved.", Ui.ON));
            }),
            row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> home(pl, null)));
        p.showDialog(dialog(txt("Menu Look", Ui.WHITE).decorate(TextDecoration.BOLD), body, inputs, sidebar(viewer, "home"), right));
    }

    private void favorites(Player p) {
        UUID viewer = p.getUniqueId();
        List<ActionButton> right = new ArrayList<>();
        for (String id : favs(viewer)) {
            Feature f = hb.registry.get(id);
            if (f != null) right.add(row(viewer, "★", f.name, "click to remove", Ui.WARN, (pl, v) -> { toggleFav(pl.getUniqueId(), f.id); favorites(pl); }));
        }
        for (Feature.Cat c : Feature.Cat.values()) if (c != Feature.Cat.BOSSES)
            right.add(row(viewer, c.icon, "Browse " + c.label, "open a feature, then press ☆ Favourite", accent(), (pl, v) -> category(pl, c, null)));
        right.add(row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> home(pl, null)));
        p.showDialog(dialog(txt("Favorites", Ui.WHITE).decorate(TextDecoration.BOLD), header("Starred features show up on Home", null), List.of(), sidebar(viewer, "home"), right));
    }

    private void lookup(Player p, String name) {
        UUID viewer = p.getUniqueId();
        List<DialogBody> body = header("A player's trust list, cooldowns and SMP-mode state", null);
        if (name != null && !name.isBlank()) {
            OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(name);
            if (target == null) body.add(DialogBody.plainMessage(txt("No player called " + name + " has joined this server.", Ui.BAD), 420));
            else for (String line : lookupLines(target)) body.add(DialogBody.plainMessage(txt(line, Ui.WHITE), 420));
        }
        List<DialogInput> inputs = List.of(DialogInput.text("player", txt("Player name", Ui.GREY)).width(ROW_W).maxLength(16).initial(name == null ? "" : name).build());
        List<ActionButton> right = List.of(
            row(viewer, "◎", "Look up", "type a name above", accent(), (pl, v) -> lookup(pl, v.getText("player"))),
            row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> home(pl, null)));
        p.showDialog(dialog(txt("Look up", Ui.WHITE).decorate(TextDecoration.BOLD), body, inputs, sidebar(viewer, "home"), right));
    }

    public List<String> lookupLines(OfflinePlayer t) {
        List<String> out = new ArrayList<>();
        UUID id = t.getUniqueId();
        out.add((t.getName() == null ? id.toString() : t.getName()) + (t.isOnline() ? " · online" : " · offline"));
        List<String> trust = new ArrayList<>();
        for (String u : hb.store.getList(hb.store.p(id, "trust"))) {
            try { String n = Bukkit.getOfflinePlayer(UUID.fromString(u)).getName(); trust.add(n == null ? u : n); } catch (Exception ignored) {}
        }
        out.add("Trusts: " + (trust.isEmpty() ? "nobody" : String.join(", ", trust)));
        long tag = hb.tags.remaining(id);
        out.add("Combat tag: " + (tag > 0 ? Parse.human(tag) + " left" : "none"));
        Player p = t.getPlayer();
        if (p != null) {
            List<String> cds = new ArrayList<>();
            for (Material m : List.of(Material.ENDER_PEARL, Material.GOLDEN_APPLE, Material.TOTEM_OF_UNDYING, Material.WIND_CHARGE, Material.MACE, Material.CHORUS_FRUIT)) {
                int ticks = p.getCooldown(m);
                if (ticks > 0) cds.add(Bans.pretty(m) + " " + Parse.human(ticks * 50L));
            }
            out.add("Cooldowns: " + (cds.isEmpty() ? "none" : String.join(", ", cds)));
            out.add(String.format(Locale.ROOT, "Health: %.1f / %.1f", p.getHealth(), p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue()));
            for (Mode m : hb.resolver.modes()) for (String s : m.state(p)) out.add(m.feature().name + ": " + s);
        } else out.add("Cooldowns and live SMP state show while the player is online.");
        return out;
    }

    private void help(Player p) {
        UUID viewer = p.getUniqueId();
        List<DialogBody> body = header("/homebase · this panel", null);
        for (String line : List.of("Click a category on the left, then a feature to switch it and change its settings.",
            "Coming soon entries aren't built yet, so they have no switch.",
            "Players only see /kit rules (rules, active modes and bans).",
            "/homebase help prints every command in chat.",
            "/homebase rollback restores an earlier config.yml.",
            "/homebase selftest runs the built-in checks on this server."))
            body.add(DialogBody.plainMessage(txt(line, Ui.WHITE), 420));
        p.showDialog(dialog(txt("Help", Ui.WHITE).decorate(TextDecoration.BOLD), body, List.of(), sidebar(viewer, "home"),
            List.of(row(viewer, "‹", "Back", "Home", Ui.GREY, (pl, v) -> { pl.performCommand("homebase help"); home(pl, null); }))));
    }

    /** Every gamerule as a toggle or number box, for one world (or all worlds). */
    public void gamerules(Player p, Component toast) { p.showDialog(gamerulesDialog(p.getUniqueId(), p.getWorld(), toast)); }

    public Dialog gamerulesDialog(UUID viewer, Component toast) { return gamerulesDialog(viewer, Bukkit.getWorlds().get(0), toast); }

    public Dialog gamerulesDialog(UUID viewer, World w, Component toast) {
        List<GameRule<?>> rules = Gr.all();
        List<DialogInput> inputs = new ArrayList<>();
        for (int n = 0; n < rules.size(); n++) {
            GameRule<?> r = rules.get(n);
            String cur = Gr.get(w, r);
            if (r.getType() == Boolean.class) inputs.add(DialogInput.bool("g" + n, txt(r.getName(), Ui.WHITE)).initial(Boolean.parseBoolean(cur)).build());
            else inputs.add(DialogInput.text("g" + n, txt(r.getName(), Ui.WHITE)).width(ROW_W).maxLength(11).initial(cur).build());
        }
        Feature f = hb.registry.get("gamerules");
        boolean all = hb.settings.b(f, "all_worlds");
        List<ActionButton> right = List.of(
            row(viewer, "✔", "Save gamerules", all ? "applies to every world" : "applies to " + w.getName(), Ui.ON, (pl, v) -> {
                int changed = 0;
                for (int n = 0; n < rules.size(); n++) {
                    GameRule<?> r = rules.get(n);
                    String val = r.getType() == Boolean.class ? String.valueOf(v.getBoolean("g" + n)) : v.getText("g" + n);
                    if (val == null || val.equals("null") || val.equals(Gr.get(pl.getWorld(), r))) continue;
                    for (World target : all ? Bukkit.getWorlds() : List.of(pl.getWorld())) if (Gr.set(target, r, val)) changed++;
                    hb.getConfig().set("features.gamerules.values." + r.getName().replace('.', '_').replace(':', '_'), val);
                    hb.getConfig().set("features.gamerules.names." + r.getName().replace('.', '_').replace(':', '_'), r.getName());
                }
                hb.settings.save();
                gamerules(pl, txt("Saved " + changed + " change(s).", Ui.ON));
            }),
            row(viewer, "‹", "Back", "Gamerules", Ui.GREY, (pl, v) -> feature(pl, f, null)));
        return dialog(txt("World › ", Ui.GREY).append(txt("Gamerules", accent()).decorate(TextDecoration.BOLD)),
            header(rules.size() + " gamerules · world " + w.getName(), toast), inputs, sidebar(viewer, Feature.Cat.WORLD.name()), right);
    }
}
