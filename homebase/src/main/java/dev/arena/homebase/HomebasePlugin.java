package dev.arena.homebase;

import dev.arena.homebase.bots.BotService;
import dev.arena.homebase.bots.VexBridge;
import dev.arena.homebase.kits.KitLibrary;
import dev.arena.homebase.core.*;
import dev.arena.homebase.edit.EditQueue;
import dev.arena.homebase.gui.Panel;
import dev.arena.homebase.gui.PlayerPages;
import dev.arena.homebase.modes.Mode;
import dev.arena.homebase.modes.Resolver;
import java.util.*;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Homebase: all-in-one Paper 1.21.11 server suite. Local storage only; no licence checks, no network calls.
 */
public final class HomebasePlugin extends JavaPlugin {
    public static final String VERSION = "1.14.0";

    public FeatureRegistry registry;
    public Settings settings;
    public Store store;
    public Modules modules;
    public Commands commands;
    public Bans bans;
    public final Tags tags = new Tags();
    public Resolver resolver;
    public EditQueue edits;
    public BotService bots;
    public VexBridge vex;
    public KitLibrary kits;
    public Panel panel;
    public dev.arena.homebase.edit.Maps maps;
    public PlayerPages pages;
    public dev.arena.homebase.modules.VoiceService voice;
    public dev.arena.homebase.bots.CrowdService crowd;
    public boolean hideTabList = true;
    /** Admin "/homebase give <name>" items, registered by running modes. */
    public final Map<String, Supplier<ItemStack>> givers = new TreeMap<>();

    @Override
    public void onEnable() {
        registry = new FeatureRegistry();
        settings = new Settings(this);
        upgradeConfig();
        settings.writeDefaults(registry.all());
        settings.writeDefaults(List.of(FeatureRegistry.STACKING));
        getConfig().addDefault("menu.accent", "purple");
        getConfig().addDefault("menu.mode_colours", true);
        getConfig().addDefault("menu.pictures", true);
        getConfig().addDefault("scripted.vanilla_look", true);
        getConfig().addDefault("scripted.hide_tab_list", true);
        getConfig().addDefault("scripted.invis_voice", "off");
        getConfig().addDefault("scripted.null_aggro_close", true);
        getConfig().addDefault("scripted.null_passive", false);
        getConfig().addDefault("scripted.null_aggro_radius", 32);
        getConfig().addDefault("scripted.clown_utilities", false);
        getConfig().addDefault("rules", List.of("Be respectful in chat.", "No cheats, x-ray or duping.", "No griefing or stealing from trusted bases.", "Staff decisions are final; appeal politely."));
        getConfig().options().copyDefaults(true);
        saveConfig();
        store = new Store(this);
        maps = new dev.arena.homebase.edit.Maps(this);
        commands = new Commands(this);
        commands.bindAll();
        ownCommands();
        bans = new Bans(this);
        edits = new EditQueue(this);
        bots = new BotService(this);
        voice = new dev.arena.homebase.modules.VoiceService(this);
        syncScriptedConfig();
        vex = new VexBridge(this);
        kits = new KitLibrary(this);
        panel = new Panel(this);
        pages = new PlayerPages(this);
        modules = new Modules(this);
        resolver = new Resolver(this);
        modules.startAll();
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
                refreshName(e.getPlayer());
                Bukkit.getScheduler().runTaskLater(HomebasePlugin.this, () -> applyTabVisibility(e.getPlayer()), 1L);
            }
            @org.bukkit.event.EventHandler
            public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
                if (voice != null) voice.onQuit(e.getPlayer().getUniqueId());
            }
        }, this);
        if (dev.arena.homebase.core.Platform.CARDBOARD) getServer().getPluginManager().registerEvents(new dev.arena.homebase.core.CardboardChat(), this);
        onModulesChanged();
        try {
            Class.forName("io.papermc.paper.dialog.Dialog");
            getLogger().info("HOMEBASE_NATIVE_DIALOG_API_OK");
        } catch (ClassNotFoundException e) {
            getLogger().severe("This server has no native dialog API. Homebase needs Paper 1.21.11 or newer.");
        }
        getLogger().info("Homebase " + VERSION + " enabled: " + enabledCount() + " of " + registry.size() + " features on ("
            + implementedCount() + " built). No licence checks; no network calls unless Discord bridge or /skin lookups are switched on.");
    }

    @Override
    public void onDisable() {
        if (modules != null) modules.stopAll();
        if (resolver != null) resolver.shutdown();
        if (vex != null) vex.killAll();
        if (bots != null) bots.removeAll();
        if (edits != null) edits.cancelAll();
        if (store != null) store.saveSync();
    }

    public int enabledCount() { return modules == null ? 0 : modules.count(); }
    public int implementedCount() { return (int) registry.all().stream().filter(Feature::implemented).count(); }

    public void onModulesChanged() {
        if (bans == null || modules == null) return;
        List<Object> sources = new ArrayList<>();
        for (Feature f : registry.all()) { Mod m = modules.get(f.id, Mod.class); if (m != null) sources.add(m); }
        bans.refresh(sources);
        if (resolver != null) resolver.refresh();
    }

    /** Copies scripted SMP settings from config.yml into the live BotService and tab/voice services. */
    public void syncScriptedConfig() {
        if (bots == null) return;
        bots.vanillaLook = getConfig().getBoolean("scripted.vanilla_look", true);
        hideTabList = getConfig().getBoolean("scripted.hide_tab_list", true);
        bots.nullAggroClose = getConfig().getBoolean("scripted.null_aggro_close", true);
        bots.nullPassive = getConfig().getBoolean("scripted.null_passive", false);
        bots.nullAggroRadius = Math.max(8.0, Math.min(64.0, getConfig().getDouble("scripted.null_aggro_radius", 32.0)));
        bots.clownUtilities = getConfig().getBoolean("scripted.clown_utilities", false);
        if (voice != null) voice.reload();
        applyAllTabVisibility();
    }

    public void applyAllTabVisibility() {
        for (Player p : Bukkit.getOnlinePlayers()) applyTabVisibility(p);
    }

    /** Hides or shows players in the TAB list while keeping their in-world player models completely visible. */
    public void applyTabVisibility(Player target) {
        if (target == null || !target.isOnline()) return;
        try {
            if (hideTabList) {
                target.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
                for (Player other : Bukkit.getOnlinePlayers()) {
                    if (!other.equals(target)) {
                        target.unlistPlayer(other);
                        other.unlistPlayer(target);
                    }
                }
            } else {
                var vanish = modules == null ? null : modules.get("vanish", dev.arena.homebase.modules.StaffMods.Vanish.class);
                for (Player other : Bukkit.getOnlinePlayers()) {
                    if (!other.equals(target)) {
                        if (vanish == null || other.canSee(target)) other.listPlayer(target);
                        if (vanish == null || target.canSee(other)) target.listPlayer(other);
                    }
                }
            }
        } catch (NoSuchMethodError | UnsupportedOperationException ignored) {
            // Cardboard packet fallback: hides/shows players in the TAB list directly without affecting bodies.
            try {
                Class<?> ev = Class.forName("dev.arena.homebase.cardboard.Events");
                java.lang.reflect.Method m = ev.getMethod("setTabVisible", Object.class, Object.class, boolean.class);
                var vanish = modules == null ? null : modules.get("vanish", dev.arena.homebase.modules.StaffMods.Vanish.class);
                for (Player other : Bukkit.getOnlinePlayers()) {
                    if (other.equals(target)) continue;
                    boolean showOther = !hideTabList && (vanish == null || target.canSee(other));
                    boolean showTarget = !hideTabList && (vanish == null || other.canSee(target));
                    m.invoke(null, other, target, showOther);
                    m.invoke(null, target, other, showTarget);
                }
            } catch (Throwable ignored2) {
                // Bridge without packet helper.
            }
        }
    }

    public void refreshAllNames() {
        for (Player p : Bukkit.getOnlinePlayers()) refreshName(p);
        if (bots != null) bots.refreshVanillaLook();
    }

    /** Tab/display name = nickname (if any) + SMP suffixes (plain vanilla when Scripted › Vanilla look is on). */
    public void refreshName(Player p) {
        String base = p.getName();
        if (modules != null && modules.running("nicknames")) {
            String nick = store.getString(store.p(p.getUniqueId(), "nick"));
            if (nick != null && !nick.isBlank()) base = nick;
        }
        Component name = Component.text(base);
        p.displayName(name);
        if (bots != null && bots.vanillaLook) {
            p.playerListName(name);
            return;
        }
        Component list = name;
        if (resolver != null) for (Mode m : resolver.modes()) {
            String s = m.suffix(p);
            if (s != null) list = list.append(Component.text(" " + s, Ui.mode(m.feature().id)));
        }
        p.playerListName(list);
    }

    public String status() {
        return "Homebase " + VERSION + " · " + enabledCount() + " of " + registry.size() + " features on · TPS " + Ui.tps();
    }

    private void ownCommands() {
        commands.register("homebase", null, this::homebase);
        commands.register("kit", null, (s, a) -> pages.kit(s, a));
    }

    private void admin(CommandSender s) { if (!s.hasPermission("homebase.admin")) throw new IllegalStateException("Homebase settings are for admins. Players can use /kit rules."); }

    private void homebase(CommandSender s, String[] a) throws Exception {
        if (a.length == 0) {
            if (s instanceof Player p && p.hasPermission("homebase.admin")) { panel.home(p); return; }
            if (!s.hasPermission("homebase.admin")) { s.sendMessage(Component.text("Server rules: /kit rules", Ui.GREY)); return; }
            s.sendMessage(Component.text(status())); return;
        }
        admin(s);
        String sub = a[0].toLowerCase(Locale.ROOT);
        String[] rest = Arrays.copyOfRange(a, 1, a.length);
        switch (sub) {
            case "status" -> {
                s.sendMessage(Component.text(status(), Ui.WHITE));
                s.sendMessage(Component.text("HOMEBASE_STATUS features_on=" + enabledCount() + " implemented=" + implementedCount() + " total=" + registry.size()
                    + " modes=" + resolver.ids() + " bots=" + bots.count() + " edits=" + edits.active() + " banned_items=" + bans.view().size(), Ui.GREY));
            }
            case "help" -> help(s);
            case "maps" -> maps.command(s, rest);
            case "voice" -> voice.command(s, rest);
            case "tablist" -> {
                boolean on = rest.length > 0
                    ? (rest[0].equalsIgnoreCase("hide") || rest[0].equalsIgnoreCase("off"))
                    : !hideTabList;
                hideTabList = on;
                getConfig().set("scripted.hide_tab_list", hideTabList);
                saveConfig();
                applyAllTabVisibility();
                Ui.ok(s, "Tab list is now " + (hideTabList ? "HIDDEN." : "VISIBLE."));
            }
            case "reload" -> { reloadAll(); Ui.ok(s, "Reloaded config.yml · " + status()); }
            case "features" -> {
                for (Feature.Cat c : Feature.Cat.values()) {
                    if (rest.length > 0 && !c.label.equalsIgnoreCase(rest[0])) continue;
                    for (Feature f : registry.in(c)) s.sendMessage(Component.text(c.label + " · " + f.id + " · " + (f.implemented() ? (modules.running(f.id) ? "ON" : "off") : "Coming soon"),
                        f.implemented() ? (modules.running(f.id) ? Ui.ON : Ui.OFF) : Ui.SOON));
                }
            }
            case "toggle" -> {
                if (rest.length < 1) throw new IllegalArgumentException("/homebase toggle <feature> [on|off]");
                Feature f = feature(rest[0]);
                boolean on = rest.length > 1 ? rest[1].equalsIgnoreCase("on") : !settings.enabled(f);
                setEnabled(f, on);
                Ui.ok(s, f.name + " is now " + (modules.running(f.id) ? "ON" : "OFF"));
            }
            case "set" -> {
                if (rest.length < 3) throw new IllegalArgumentException("/homebase set <feature> <setting> <value>");
                Feature f = registry.get(rest[0]);
                if (f == null) throw new IllegalArgumentException("Unknown feature " + rest[0]);
                Feature.Setting st = f.setting(rest[1]);
                if (st == null) throw new IllegalArgumentException("Unknown setting " + rest[1]);
                String value = String.join(" ", Arrays.copyOfRange(rest, 2, rest.length));
                settings.set(f, st.key(), coerce(st, value));
                settings.save();
                modules.apply(f);
                onModulesChanged();
                Ui.ok(s, f.name + " · " + st.label() + " = " + value);
            }
            case "rollback" -> {
                if (rest.length == 0) {
                    List<java.nio.file.Path> snaps = settings.snapshots();
                    if (snaps.isEmpty()) Ui.info(s, "No config snapshots yet. One is made every time settings are saved.");
                    for (int n = 0; n < Math.min(10, snaps.size()); n++) Ui.info(s, "#" + (n + 1) + "  " + snaps.get(n).getFileName());
                    Ui.info(s, "Restore with /homebase rollback <#>");
                    return;
                }
                settings.rollback(Integer.parseInt(rest[0]));
                reloadAll();
                Ui.ok(s, "Restored config snapshot #" + rest[0] + " · " + status());
            }
            case "give" -> {
                if (rest.length < 1) { Ui.info(s, "Items: " + (givers.isEmpty() ? "none (turn on an SMP mode)" : String.join(", ", givers.keySet()))); return; }
                Supplier<ItemStack> g = givers.get(rest[0].toLowerCase(Locale.ROOT));
                if (g == null) throw new IllegalArgumentException("Unknown item. Available: " + String.join(", ", givers.keySet()));
                Player target = rest.length > 1 ? Ui.online(rest[1]) : Ui.player(s);
                target.getInventory().addItem(g.get()).values().forEach(left -> target.getWorld().dropItem(target.getLocation(), left));
                Ui.ok(s, "Gave " + rest[0] + " to " + target.getName());
            }
            case "selftest" -> new SelfTest(this, s, rest.length > 0 && rest[0].equalsIgnoreCase("quick")).start();
            default -> {
                Commands.Handler h = commands.sub(sub);
                if (h == null) throw new IllegalArgumentException(Commands.SUB_FEATURE.containsKey(sub) ? commands.offMessage(Commands.SUB_FEATURE.get(sub)) : "Unknown subcommand. Try /homebase help");
                h.run(s, rest);
            }
        }
    }

    public Feature feature(String id) {
        Feature f = registry.get(id);
        if (f == null) throw new IllegalArgumentException("Unknown feature " + id);
        if (!f.implemented()) throw new IllegalArgumentException(f.name + " is coming soon and has no switch yet.");
        return f;
    }

    public void setEnabled(Feature f, boolean on) {
        settings.setEnabled(f, on);
        settings.save();
        modules.apply(f);
        onModulesChanged();
    }

    public static Object coerce(Feature.Setting st, String value) {
        return switch (st.kind()) {
            case BOOL -> Boolean.parseBoolean(value) || value.equalsIgnoreCase("on") || value.equalsIgnoreCase("yes");
            case INT -> {
                int v;
                try { v = (int) Math.round(Double.parseDouble(value.trim())); }
                catch (NumberFormatException e) { throw new IllegalArgumentException(st.label() + " needs a number"); }
                yield Math.max(st.min(), Math.min(st.max(), v));
            }
            case CHOICE -> {
                if (!st.options().contains(value)) throw new IllegalArgumentException(st.label() + " must be one of " + st.options());
                yield value;
            }
            case TEXT -> value;
        };
    }

    public void reloadAll() {
        modules.stopAll();
        reloadConfig();
        upgradeConfig();
        settings.writeDefaults(registry.all());
        settings.writeDefaults(List.of(FeatureRegistry.STACKING));
        modules.startAll();
        if (dev.arena.homebase.core.Platform.CARDBOARD) getServer().getPluginManager().registerEvents(new dev.arena.homebase.core.CardboardChat(), this);
        onModulesChanged();
        try {
            Class.forName("io.papermc.paper.dialog.Dialog");
            getLogger().info("HOMEBASE_NATIVE_DIALOG_API_OK");
        } catch (ClassNotFoundException e) {
            getLogger().severe("This server has no native dialog API. Homebase needs Paper 1.21.11 or newer.");
        }
    }

    /**
     * One-time changes for configs saved by 1.1.0: it stored Practice bots and Bot armies as off (which made /bot
     * unavailable) and long strike cooldowns. Afterwards the admin's choices are kept. Call before defaults are added.
     */
    private void upgradeConfig() {
        int from = getConfig().isSet("config_version") ? getConfig().getInt("config_version") : 1;
        if (from >= 4) return;
        if (from < 2) for (String id : new String[]{"bots", "bot_armies"})
            if (getConfig().isSet("features." + id + ".enabled")) {
                getConfig().set("features." + id + ".enabled", true);
                getLogger().info("Upgraded config: " + id + " is now on, so /bot works.");
            }
        for (String key : new String[]{"nuke_cd", "stab_cd", "dogs_cd"})
            if (getConfig().isSet("features.unstable." + key)) getConfig().set("features.unstable." + key, 0);
        // 1.4.0: bots got much cheaper, so raise limits that were still at the old defaults.
        if (getConfig().getInt("features.bots.max_bots") == 40) getConfig().set("features.bots.max_bots", 500);
        if (getConfig().getInt("features.bot_armies.army_cap") == 60) getConfig().set("features.bot_armies.army_cap", 200);
        getConfig().set("config_version", 4);
        saveConfig();
    }

    public void help(CommandSender s) {
        s.sendMessage(Component.text("Homebase " + VERSION + " commands", NamedTextColor.LIGHT_PURPLE));
        for (String line : List.of(
            "/homebase · this panel (admins)",
            "/homebase maps [load <name>] · worlds and schematics from plugins/Homebase/maps",
            "/bot war <army> <army> [size] [tier] · two armies fight (see the Armies tab)",
            "/homebase status | reload | features [category] | toggle <id> [on|off] | set <id> <key> <value>",
            "/homebase rollback [#] · restore an earlier config.yml",
            "/homebase give <item> [player] · SMP items (gems, strikes, hearts...)",
            "/homebase selftest [quick] · run the built-in checks on this server",
            "/kit rules · rules, active modes and banned items (everyone)",
            "/kits · kit menu · /kit <name> · /kit preview <name>",
            "/kit save|give|delete <name> · /kit list · kits (admins; also Kits in the panel)",
            "/bot spawn|army|walk|follow|stay|list|remove|trader · bots (VexBot bots when VexBot is installed)",
            "/duel <player> [kit] · /teams · /shop · /pv · /bounty · /report · /event · /afk · /sit · /trash (when those features are on)",
            "/homebase recipe | undo <player> <time> | event | koth | reports | export | chunkloader | witherking | warden | nulltitan",
            "//wand //pos1 //pos2 //set //replace //copy //paste //undo //sphere //cyl //pyramid //brush //schem")) {
            s.sendMessage(Component.text(line, Ui.GREY));
        }
        if (!commands.subNames().isEmpty()) s.sendMessage(Component.text("Feature subcommands: " + String.join(", ", commands.subNames()), Ui.GREY));
    }
}
