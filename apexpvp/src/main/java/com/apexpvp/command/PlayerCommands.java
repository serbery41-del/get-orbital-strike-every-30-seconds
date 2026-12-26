package com.apexpvp.command;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.config.Messages;
import com.apexpvp.gui.KitEditorGui;
import com.apexpvp.gui.MatchEndInventoryGui;
import com.apexpvp.kit.Kit;
import com.apexpvp.kit.KitCategory;
import com.apexpvp.match.InventorySnapshot;
import com.apexpvp.match.Match;
import com.apexpvp.match.MatchFormat;
import com.apexpvp.practice.PracticeDrill;
import com.apexpvp.practice.PracticeService;
import com.apexpvp.schematic.BundledMaps;
import com.apexpvp.storage.LeaderboardService;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

/** Every player-facing command (spec section 2). Aliases come from plugin.yml. */
public final class PlayerCommands implements TabExecutor {
    private final ApexPvP plugin;

    public PlayerCommands(ApexPvP plugin) { this.plugin = plugin; }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) { plugin.messages().send(sender, "general.players-only"); return true; }
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null) { plugin.messages().send(p, "general.loading"); return true; }
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "duel" -> duel(p, ap, args);
            case "accept" -> { if (args.length == 0 && plugin.duels().incoming(p.getUniqueId()).size() > 1) plugin.dialogs().duelRequests(p); else plugin.duels().accept(ap, args.length > 0 ? args[0] : null); }
            case "decline" -> plugin.duels().decline(ap, args.length > 0 ? args[0] : null);
            case "party" -> party(p, ap, args);
            case "spectate" -> spectate(p, ap, args);
            case "leave" -> leave(p, ap);
            case "hub" -> hub(p, ap);
            case "profile" -> profile(p, ap, args);
            case "leaderboard" -> plugin.dialogs().leaderboard(p, args.length > 0 && plugin.kits().get(args[0]) != null ? plugin.kits().get(args[0]).id : LeaderboardService.WINS);
            case "kiteditor" -> {
                if (args.length > 0) {
                    Kit k = plugin.kits().get(args[0]);
                    if (k == null) plugin.messages().send(p, "kit.unknown", Messages.p("kit", args[0]));
                    else KitEditorGui.open(plugin, p, ap, k);
                } else plugin.dialogs().kitEditorSelect(p);
            }
            case "queue" -> queue(p, ap, args);
            case "map" -> map(p, ap, args);
            case "ping" -> ping(p, args);
            case "rematch" -> plugin.duels().rematch(ap);
            case "inv" -> inv(p, ap, args);
            case "settings" -> plugin.dialogs().settings(p);
            case "fastcrystal" -> toggleFastCrystal(p, ap);
            case "healthindicators" -> toggleHealth(p, ap);
            case "practice" -> practice(p, ap, args);
            default -> { return false; }
        }
        return true;
    }

    private void duel(Player p, ApexPlayer ap, String[] args) {
        if (args.length == 0) {
            if (!plugin.duels().incoming(p.getUniqueId()).isEmpty()) plugin.dialogs().duelRequests(p);
            else plugin.messages().send(p, "duel.usage");
            return;
        }
        Player t = Bukkit.getPlayerExact(args[0]);
        if (t == null) { plugin.messages().send(p, "general.player-not-found", Messages.p("player", args[0])); return; }
        if (args.length == 1) { plugin.dialogs().duelRequest(p, t); return; }
        Kit k = plugin.kits().get(args[1]);
        if (k == null) { plugin.messages().send(p, "kit.unknown", Messages.p("kit", args[1])); return; }
        MatchFormat f = args.length > 2 ? MatchFormat.parse(args[2], MatchFormat.BO1) : MatchFormat.BO1;
        String arena = args.length > 3 ? mapId(args[3]) : null;
        if (args.length > 3 && arena == null) { plugin.messages().send(p, "map.unknown", Messages.p("map", args[3])); return; }
        plugin.duels().send(ap, t, k, f, arena);
    }

    private void party(Player p, ApexPlayer ap, String[] args) {
        if (args.length == 0) { plugin.dialogs().party(p); return; }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String arg = args.length > 1 ? args[1] : null;
        switch (sub) {
            case "create" -> plugin.parties().create(ap);
            case "invite" -> {
                Player t = arg == null ? null : Bukkit.getPlayerExact(arg);
                if (t == null) plugin.messages().send(p, "general.player-not-found", Messages.p("player", arg == null ? "" : arg));
                else plugin.parties().invite(ap, t);
            }
            case "accept", "join" -> {
                Player t = arg == null ? null : Bukkit.getPlayerExact(arg);
                if (t == null) plugin.messages().send(p, "general.player-not-found", Messages.p("player", arg == null ? "" : arg));
                else plugin.parties().accept(ap, t);
            }
            case "leave" -> plugin.parties().leave(ap, false);
            case "kick" -> { if (arg != null) plugin.parties().kick(ap, arg); else plugin.messages().send(p, "party.usage"); }
            case "disband" -> plugin.parties().disband(ap);
            case "leader", "transfer" -> { if (arg != null) plugin.parties().transfer(ap, arg); else plugin.messages().send(p, "party.usage"); }
            case "split", "ffa" -> {
                Kit k = arg == null ? null : plugin.kits().get(arg);
                if (k == null) plugin.messages().send(p, "kit.unknown", Messages.p("kit", arg == null ? "" : arg));
                else plugin.parties().startEvent(ap, k, sub.equals("ffa"));
            }
            case "duel" -> {
                Player t = arg == null ? null : Bukkit.getPlayerExact(arg);
                if (t == null) { plugin.messages().send(p, "general.player-not-found", Messages.p("player", arg == null ? "" : arg)); return; }
                if (args.length > 2) {
                    Kit k = plugin.kits().get(args[2]);
                    if (k == null) { plugin.messages().send(p, "kit.unknown", Messages.p("kit", args[2])); return; }
                    plugin.duels().send(ap, t, k, args.length > 3 ? MatchFormat.parse(args[3], MatchFormat.BO1) : MatchFormat.BO1, null);
                } else plugin.dialogs().duelRequest(p, t);
            }
            case "list", "info" -> plugin.dialogs().party(p);
            case "chat" -> {
                if (ap.party() == null) { plugin.messages().send(p, "party.none"); return; }
                if (args.length < 2) { plugin.messages().send(p, "party.usage"); return; }
                String msg = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                plugin.parties().broadcast(ap.party(), "party.chat", Messages.p("player", p.getName()), Messages.p("message", msg));
            }
            default -> {
                Player t = Bukkit.getPlayerExact(args[0]);
                if (t != null) plugin.parties().invite(ap, t);
                else plugin.messages().send(p, "party.usage");
            }
        }
    }

    private void spectate(Player p, ApexPlayer ap, String[] args) {
        if (args.length == 0) { plugin.dialogs().spectate(p); return; }
        Player t = Bukkit.getPlayerExact(args[0]);
        ApexPlayer ta = t == null ? null : plugin.profiles().get(t.getUniqueId());
        if (ta == null || !ta.inMatch()) { plugin.messages().send(p, "spectate.not-fighting", Messages.p("player", args[0])); return; }
        if (ap.inMatch()) { plugin.messages().send(p, "queue.busy"); return; }
        plugin.matches().addSpectator(ap, ta.match());
        plugin.lobby().giveSpectatorItems(p);
    }

    private void leave(Player p, ApexPlayer ap) {
        if (plugin.practice().isPracticing(ap.uuid())) { plugin.practice().stop(ap, true); return; }
        if (ap.inMatch()) { plugin.matches().leave(ap, false); plugin.messages().send(p, "match.left"); return; }
        if (ap.spectating() != null) { plugin.matches().removeSpectator(ap, true); return; }
        if (ap.queueEntry() != null) { plugin.queues().leave(ap, true); return; }
        if (ap.party() != null) { plugin.parties().leave(ap, false); return; }
        plugin.messages().send(p, "general.nothing-to-leave");
    }

    private void hub(Player p, ApexPlayer ap) {
        if (plugin.practice().isPracticing(ap.uuid())) {
            plugin.practice().stop(ap, true);
            plugin.messages().send(p, "lobby.teleported");
            return;
        }
        if (ap.inMatch()) plugin.matches().leave(ap, false);
        else if (ap.spectating() != null) plugin.matches().removeSpectator(ap, true);
        else {
            if (ap.queueEntry() != null) plugin.queues().leave(ap, false);
            plugin.lobby().send(p, ap);
        }
        plugin.messages().send(p, "lobby.teleported");
    }

    private void profile(Player p, ApexPlayer ap, String[] args) {
        if (args.length == 0) { plugin.dialogs().profile(p, ap.profile()); return; }
        Player t = Bukkit.getPlayerExact(args[0]);
        ApexPlayer ta = t == null ? null : plugin.profiles().get(t.getUniqueId());
        if (ta != null) { plugin.dialogs().profile(p, ta.profile()); return; }
        String name = args[0];
        plugin.storage().findUuid(name).thenCompose(opt -> opt.isEmpty()
                ? java.util.concurrent.CompletableFuture.<com.apexpvp.storage.ProfileData>completedFuture(null)
                : plugin.storage().loadProfile(opt.get()))
            .whenComplete((data, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) return;
                if (err != null || data == null) plugin.messages().send(p, "general.player-not-found", Messages.p("player", name));
                else plugin.dialogs().profile(p, data);
            }));
    }

    private void queue(Player p, ApexPlayer ap, String[] args) {
        if (args.length == 0) { plugin.dialogs().queueCategories(p, true); return; }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "leave" -> { if (!plugin.queues().leave(ap, true)) plugin.messages().send(p, "queue.not-queued"); }
            case "ranked", "casual" -> {
                boolean ranked = sub.equals("ranked");
                if (args.length < 2) { plugin.dialogs().queueCategories(p, ranked); return; }
                Kit k = plugin.kits().get(args[1]);
                if (k == null) {
                    KitCategory c = KitCategory.parse(args[1]);
                    if (c != null) plugin.dialogs().queue(p, ranked, c);
                    else plugin.messages().send(p, "kit.unknown", Messages.p("kit", args[1]));
                    return;
                }
                if (args.length > 2 && !applyMapArg(p, ap, args[2])) return;
                String err = plugin.queues().join(ap, k, ranked);
                if (err != null) plugin.messages().send(p, err);
            }
            default -> {
                Kit k = plugin.kits().get(sub);
                if (k == null) { plugin.messages().send(p, "queue.usage"); return; }
                if (args.length > 1 && !applyMapArg(p, ap, args[1])) return;
                String err = plugin.queues().join(ap, k, false);
                if (err != null) plugin.messages().send(p, err);
            }
        }
    }

    private void practice(Player p, ApexPlayer ap, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("stop")) {
            if (!plugin.practice().stop(ap, true)) plugin.messages().send(p, "practice.not-practicing");
            return;
        }
        if (args.length == 0) { plugin.dialogs().practiceMenu(p); return; }
        PracticeDrill drill = PracticeDrill.parse(args[0]);
        if (drill == null) { plugin.messages().send(p, "practice.usage"); return; }
        Kit kit = args.length > 1 ? plugin.kits().get(args[1]) : null;
        if (args.length > 1 && kit == null) { plugin.messages().send(p, "kit.unknown", Messages.p("kit", args[1])); return; }
        if (kit == null) kit = plugin.kits().get(ap.lastKit != null ? ap.lastKit : "spear-mace");
        if (kit == null) kit = plugin.kits().get("spear-mace");
        if (kit == null) { plugin.messages().send(p, "practice.no-kit"); return; }
        PracticeService.Difficulty diff = PracticeService.Difficulty.parse(args.length > 2 ? args[2] : null, PracticeService.Difficulty.NORMAL);
        p.closeDialog();
        plugin.practice().start(ap, drill, kit, diff);
    }

    /** /map [id|random]: browse bundled maps in a dialog, or set/clear the preferred map directly. */
    private void map(Player p, ApexPlayer ap, String[] args) {
        if (args.length == 0) { plugin.dialogs().mapPicker(p, true, null); return; }
        if (List.of("random", "any", "off", "clear").contains(args[0].toLowerCase(Locale.ROOT))) {
            ap.preferredMap = null;
            plugin.messages().send(p, "map.cleared");
            return;
        }
        String found = mapId(args[0]);
        if (found == null) { plugin.messages().send(p, "map.unknown", Messages.p("map", args[0])); return; }
        ap.preferredMap = found;
        plugin.messages().send(p, "map.set", Messages.p("map", mapDisplay(found)));
    }

    /** Sets the preferred map from a command argument; false (with a message) when the map does not exist. */
    private boolean applyMapArg(Player p, ApexPlayer ap, String arg) {
        if (List.of("random", "any", "off", "clear").contains(arg.toLowerCase(Locale.ROOT))) { ap.preferredMap = null; return true; }
        String found = mapId(arg);
        if (found == null) { plugin.messages().send(p, "map.unknown", Messages.p("map", arg)); return false; }
        ap.preferredMap = found;
        return true;
    }

    /** Resolves a bundled map id or arena name (case-insensitive) to its canonical id/name, or null. */
    private String mapId(String arg) {
        for (BundledMaps.Entry e : BundledMaps.MAPS) if (e.mapId().equalsIgnoreCase(arg)) return e.mapId();
        var a = plugin.arenas().get(arg);
        return a == null ? null : a.name;
    }

    private String mapDisplay(String id) {
        for (BundledMaps.Entry e : BundledMaps.MAPS) if (e.mapId().equalsIgnoreCase(id)) return e.display();
        return id;
    }

    private void ping(Player p, String[] args) {
        Player t = args.length > 0 ? Bukkit.getPlayerExact(args[0]) : p;
        if (t == null) { plugin.messages().send(p, "general.player-not-found", Messages.p("player", args[0])); return; }
        int ms = t.getPing();
        String colour = ms < 60 ? "<green>" : ms < 120 ? "<yellow>" : ms < 200 ? "<gold>" : "<red>";
        plugin.messages().send(p, "general.ping", Messages.p("player", t.getName()), Messages.mini("ping", colour + ms));
    }

    private void inv(Player p, ApexPlayer ap, String[] args) {
        if (args.length == 0) {
            List<InventorySnapshot> l = plugin.matches().inventories(ap.lastMatchId);
            if (l.isEmpty()) { plugin.messages().send(p, "inventory.none"); return; }
            MatchEndInventoryGui.open(plugin, p, l, 0);
            return;
        }
        Player t = Bukkit.getPlayerExact(args[0]);
        UUID id = t != null ? t.getUniqueId() : null;
        if (id == null) {
            for (InventorySnapshot s : plugin.matches().inventories(ap.lastMatchId)) if (s.ownerName().equalsIgnoreCase(args[0])) id = s.owner();
        }
        InventorySnapshot s = id == null ? null : plugin.matches().inventory(id);
        if (s == null) { plugin.messages().send(p, "inventory.none"); return; }
        List<InventorySnapshot> group = plugin.matches().inventories(s.matchId());
        if (group.isEmpty()) group = List.of(s);
        int idx = 0;
        for (int i = 0; i < group.size(); i++) if (group.get(i).owner().equals(s.owner())) idx = i;
        MatchEndInventoryGui.open(plugin, p, group, idx);
    }

    private void toggleFastCrystal(Player p, ApexPlayer ap) {
        if (!plugin.cfg().fastCrystalEnabled) { plugin.messages().send(p, "settings.fast-crystal-off-server"); return; }
        if (!plugin.cfg().fastCrystalToggleable) { plugin.messages().send(p, "settings.not-toggleable"); return; }
        ap.settings().fastCrystal = !ap.settings().fastCrystal;
        plugin.profiles().saveSettings(ap);
        plugin.messages().send(p, ap.settings().fastCrystal ? "settings.fast-crystal-on" : "settings.fast-crystal-off");
    }

    private void toggleHealth(Player p, ApexPlayer ap) {
        if (!plugin.cfg().healthIndicatorsEnabled) { plugin.messages().send(p, "settings.health-off-server"); return; }
        ap.settings().healthIndicators = !ap.settings().healthIndicators;
        plugin.profiles().saveSettings(ap);
        plugin.display().applySettings(p, ap);
        plugin.messages().send(p, ap.settings().healthIndicators ? "settings.health-on" : "settings.health-off");
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        switch (cmd) {
            case "duel" -> {
                if (args.length == 1) players(out);
                else if (args.length == 2) out.addAll(plugin.kits().ids());
                else if (args.length == 3) for (MatchFormat f : MatchFormat.values()) out.add(f.name().toLowerCase(Locale.ROOT));
                else if (args.length == 4) plugin.arenas().all().forEach(a -> out.add(a.name));
            }
            case "accept", "decline" -> { if (args.length == 1) plugin.duels().incoming(((Player) sender).getUniqueId()).forEach(r -> out.add(r.senderName())); }
            case "party" -> {
                if (args.length == 1) out.addAll(List.of("create", "invite", "accept", "leave", "kick", "disband", "leader", "split", "ffa", "duel", "list", "chat"));
                else if (args.length == 2 && List.of("split", "ffa").contains(args[0].toLowerCase(Locale.ROOT))) out.addAll(plugin.kits().ids());
                else if (args.length == 2) players(out);
                else if (args.length == 3 && args[0].equalsIgnoreCase("duel")) out.addAll(plugin.kits().ids());
            }
            case "spectate", "ping", "profile", "inv" -> { if (args.length == 1) players(out); }
            case "practice" -> {
                if (args.length == 1) out.addAll(List.of("stop", "lunge", "slam", "spar"));
                else if (args.length == 2) out.addAll(PracticeService.kitIds());
                else if (args.length == 3) out.addAll(List.of("easy", "normal", "hard"));
            }
            case "leaderboard", "kiteditor" -> { if (args.length == 1) out.addAll(plugin.kits().ids()); }
            case "queue" -> {
                if (args.length == 1) { out.addAll(List.of("ranked", "casual", "leave")); out.addAll(plugin.kits().ids()); }
                else if (args.length == 2 && !args[0].equalsIgnoreCase("leave")) {
                    out.addAll(plugin.kits().ids());
                    for (KitCategory c : KitCategory.values()) out.add(c.name().toLowerCase(Locale.ROOT));
                }
                else if (args.length == 3) mapIds(out);
            }
            case "map" -> { if (args.length == 1) mapIds(out); }
            default -> {}
        }
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(last));
        Collections.sort(out);
        return out;
    }

    private static void players(List<String> out) { for (Player o : Bukkit.getOnlinePlayers()) out.add(o.getName()); }

    private static void mapIds(List<String> out) {
        out.add("random");
        for (BundledMaps.Entry e : BundledMaps.MAPS) out.add(e.mapId());
    }

    static Match matchOf(ApexPvP plugin, Player p) {
        ApexPlayer a = plugin.profiles().get(p.getUniqueId());
        return a == null ? null : a.inMatch() ? a.match() : a.spectating();
    }
}
