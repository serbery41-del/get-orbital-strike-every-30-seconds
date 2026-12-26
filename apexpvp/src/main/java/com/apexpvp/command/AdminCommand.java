package com.apexpvp.command;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import com.apexpvp.arena.Arena;
import com.apexpvp.arena.ArenaTag;
import com.apexpvp.config.Messages;
import com.apexpvp.gui.AdminKitGui;
import com.apexpvp.kit.Kit;
import com.apexpvp.kit.KitRegistry;
import com.apexpvp.match.Match;
import com.apexpvp.match.MatchManager;
import com.apexpvp.schematic.SchematicService;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

/** /apexpvp — administration: reload, lobby, kits, arenas, schematics, matches and diagnostics. */
public final class AdminCommand implements TabExecutor {
    private final ApexPvP plugin;
    private final WorldEditService worldEdit;

    public AdminCommand(ApexPvP plugin) {
        this.plugin = plugin;
        this.worldEdit = new WorldEditService(plugin);
    }

    private void say(CommandSender s, String mini) { s.sendMessage(Messages.mm(plugin.messages().raw("prefix") + mini)); }

    private Consumer<String> feedback(CommandSender s) {
        UUID id = s instanceof Player p ? p.getUniqueId() : null;
        return msg -> Bukkit.getScheduler().runTask(plugin, () -> {
            CommandSender to = id == null ? Bukkit.getConsoleSender() : Bukkit.getPlayer(id);
            if (to != null) to.sendMessage(Messages.mm(plugin.messages().raw("prefix") + "<gray>").append(net.kyori.adventure.text.Component.text(msg)));
        });
    }

    private static String root(Throwable t) {
        while (t.getCause() != null && (t instanceof java.util.concurrent.CompletionException || t instanceof java.util.concurrent.ExecutionException)) t = t.getCause();
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    @Override
    public boolean onCommand(CommandSender s, Command command, String label, String[] a) {
        if (!s.hasPermission("apexpvp.admin")) { plugin.messages().send(s, "general.no-permission"); return true; }
        if (a.length == 0) { help(s); return true; }
        try {
            switch (a[0].toLowerCase(Locale.ROOT)) {
                case "reload" -> { plugin.reloadAll(); say(s, "<green>Reloaded config, messages, kits and schematic settings."); }
                case "setlobby" -> {
                    if (!(s instanceof Player p)) { plugin.messages().send(s, "general.players-only"); return true; }
                    plugin.lobby().setSpawn(p.getLocation());
                    say(s, "<green>Lobby spawn set to your position.");
                }
                case "build" -> {
                    if (!(s instanceof Player p)) { plugin.messages().send(s, "general.players-only"); return true; }
                    ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
                    if (ap.inMatch()) { say(s, "<red>Not during a match."); return true; }
                    ap.buildMode = !ap.buildMode;
                    if (ap.buildMode) { p.getInventory().clear(); p.setGameMode(GameMode.CREATIVE); }
                    else plugin.lobby().send(p, ap);
                    plugin.lobby().refreshVisibility();
                    say(s, ap.buildMode ? "<yellow>Build mode on (lobby protection bypassed)." : "<green>Build mode off.");
                }
                case "kit" -> kit(s, a);
                case "we", "worldedit" -> worldEdit(s, a);
                case "arena" -> arena(s, a);
                case "schem", "schematic" -> schem(s, a);
                case "match" -> match(s, a);
                case "jobs" -> {
                    List<String> jobs = plugin.jobs().describe();
                    say(s, "<gray>Tick jobs: <white>" + jobs.size());
                    for (String j : jobs) say(s, "<dark_gray>• <gray>" + j);
                }
                case "info" -> {
                    say(s, "<gray>Storage: <white>" + plugin.storage().name() + "<gray> · Kits: <white>" + plugin.kits().all().size()
                        + "<gray> · Arenas: <white>" + plugin.arenas().all().size() + "<gray> · Matches: <white>" + plugin.matches().active().size()
                        + "<gray> · Queued: <white>" + plugin.queues().total());
                }
                default -> help(s);
            }
        } catch (IllegalArgumentException e) {
            say(s, "<red>" + e.getMessage());
        }
        return true;
    }

    private void help(CommandSender s) {
        say(s, "<gold><bold>ApexPvP admin");
        for (String l : List.of(
            "/apexpvp reload · setlobby · build · info · jobs",
            "/apexpvp kit list | admin <id> | save <id> | reset <id> | give <id> [player]",
            "/apexpvp we pos1|pos2 [x y z] · set <block> · replace <from> <to> · copy · cut · paste · info · clear",
            "/apexpvp arena list | info <name> | tp <name> | setspawn <name> <1|2> | delete <name> | repaste <name> | fallback [tag] [copies]",
            "/apexpvp schem list | browse | search <query> [--tag T] | fetch <url-or-id> <name> | import <file> | score <name> | paste <name> <arena> <tags…> [--force]",
            "/apexpvp match list | end <id>")) s.sendMessage(Messages.mm("<gray>").append(net.kyori.adventure.text.Component.text(l)));
    }

    // ------------------------------------------------------------------ kits

    private void kit(CommandSender s, String[] a) throws IllegalArgumentException {
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        switch (sub) {
            case "list" -> {
                StringBuilder sb = new StringBuilder();
                for (Kit k : plugin.kits().all()) sb.append(k.overridden ? "<yellow>" : "<white>").append(k.id).append(" ");
                say(s, "<gray>Kits (<yellow>yellow</yellow> = edited in game): " + sb.toString().trim());
            }
            case "admin" -> {
                if (!(s instanceof Player p)) { plugin.messages().send(s, "general.players-only"); return; }
                Kit k = need(a, 2);
                ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
                if (ap != null && ap.inMatch()) { say(s, "<red>Not during a match."); return; }
                if (ap != null && ap.state() == PlayerState.EDITING) { say(s, "<red>Close the kit editor first."); return; }
                if (ap != null && ap.spectating() != null) plugin.matches().removeSpectator(ap, false);
                AdminKitGui.open(plugin, p, k);
                say(s, "<gray>Editing kit <white>" + k.id + "</white>: swap anything in the window, then hit <green>Save</green> to apply it for everyone.");
            }
            case "save" -> {
                if (!(s instanceof Player p)) { plugin.messages().send(s, "general.players-only"); return; }
                Kit k = need(a, 2);
                checkNoLobbyItems(p);
                try {
                    plugin.kits().saveOverride(k.id, KitRegistry.capture(p.getInventory()));
                } catch (java.io.IOException e) {
                    say(s, "<red>Could not save: " + e.getMessage());
                    return;
                }
                say(s, "<green>Kit " + k.id + " saved from your inventory. Player layouts that no longer match will fall back to the default.");
            }
            case "reset" -> {
                Kit k = need(a, 2);
                try {
                    say(s, plugin.kits().resetOverride(k.id) ? "<green>Kit " + k.id + " reset to kits.yml." : "<gray>Kit " + k.id + " had no in-game edit.");
                } catch (java.io.IOException e) {
                    say(s, "<red>Could not reset: " + e.getMessage());
                }
            }
            case "give" -> {
                Kit k = need(a, 2);
                Player t = a.length > 3 ? Bukkit.getPlayerExact(a[3]) : s instanceof Player p ? p : null;
                if (t == null) { say(s, "<red>Player not found."); return; }
                ApexPlayer ap = plugin.profiles().get(t.getUniqueId());
                if (ap == null || ap.inMatch()) { say(s, "<red>Player is busy."); return; }
                plugin.layouts().apply(t, ap, k);
                say(s, "<green>Gave " + k.id + " to " + t.getName() + ".");
            }
            default -> help(s);
        }
    }

    /** Guard so admins don't save a kit while holding the lobby hotbar. */
    private void checkNoLobbyItems(Player p) {
        for (org.bukkit.inventory.ItemStack it : p.getInventory().getContents()) {
            if (plugin.lobby().action(it) != null)
                throw new IllegalArgumentException("Your inventory still holds lobby items; use /apexpvp build or /apexpvp kit give first.");
        }
    }

    private Kit need(String[] a, int i) {
        if (a.length <= i) throw new IllegalArgumentException("Missing kit id.");
        Kit k = plugin.kits().get(a[i]);
        if (k == null) throw new IllegalArgumentException("Unknown kit: " + a[i]);
        return k;
    }

    // ------------------------------------------------------------------ built-in WorldEdit

    private void worldEdit(CommandSender s, String[] a) {
        if (!(s instanceof Player p)) { plugin.messages().send(s, "general.players-only"); return; }
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "info";
        switch (sub) {
            case "pos1", "pos2" -> say(s, "<green>" + worldEdit.pos(p, sub.equals("pos1"), weLocation(p, a)));
            case "info" -> say(s, "<gray>" + worldEdit.info(p));
            case "clear" -> say(s, "<green>" + worldEdit.clear(p));
            case "set" -> {
                if (a.length < 3) throw new IllegalArgumentException("Usage: /apexpvp we set <block> (e.g. stone, minecraft:oak_planks, air)");
                say(s, "<green>" + worldEdit.set(p, weBlock(a[2])));
            }
            case "replace" -> {
                if (a.length < 4) throw new IllegalArgumentException("Usage: /apexpvp we replace <from> <to>");
                say(s, "<green>" + worldEdit.replace(p, weBlock(a[2]), weBlock(a[3])));
            }
            case "copy" -> say(s, "<green>" + worldEdit.copy(p, false));
            case "cut" -> say(s, "<green>" + worldEdit.copy(p, true));
            case "paste" -> say(s, "<gray>" + worldEdit.paste(p, feedback(s)));
            default -> say(s, "<yellow>Usage: /apexpvp we pos1|pos2 [x y z] · set <block> · replace <from> <to> · copy · cut · paste · info · clear");
        }
    }

    /** Optional explicit coordinates (/apexpvp we pos1 100 64 -200), otherwise the block the admin stands in. */
    private static Location weLocation(Player p, String[] a) {
        if (a.length >= 5) {
            try {
                return new Location(p.getWorld(), Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Coordinates must be whole numbers: /apexpvp we pos1 <x> <y> <z>.");
            }
        }
        Location l = p.getLocation();
        return new Location(l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    private static BlockData weBlock(String spec) {
        try {
            return Bukkit.createBlockData(spec.trim().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown block: " + spec);
        }
    }

    // ------------------------------------------------------------------ arenas

    private Arena needArena(String[] a, int i) {
        if (a.length <= i) throw new IllegalArgumentException("Missing arena name.");
        Arena ar = plugin.arenas().get(a[i]);
        if (ar == null) throw new IllegalArgumentException("Unknown arena: " + a[i]);
        return ar;
    }

    private void arena(CommandSender s, String[] a) {
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        switch (sub) {
            case "list" -> {
                if (plugin.arenas().all().isEmpty()) { say(s, "<gray>No arenas yet. Try <white>/apexpvp arena fallback</white>."); return; }
                for (ArenaTag t : ArenaTag.values()) {
                    StringBuilder sb = new StringBuilder();
                    for (Arena ar : plugin.arenas().all()) if (ar.tags.contains(t)) sb.append(ar.busy() ? "<red>" : "<green>").append(ar.name).append(" ");
                    if (sb.length() > 0) say(s, "<gold>" + t.pretty + ": " + sb.toString().trim());
                }
            }
            case "info" -> {
                Arena ar = needArena(a, 2);
                say(s, "<white>" + ar.name + " <gray>tags " + ar.tags + " · " + ar.sizeX + "×" + ar.sizeY + "×" + ar.sizeZ + " · quality " + ar.quality
                    + " · source " + ar.source + " · " + (ar.busy() ? "<red>busy" : "<green>free"));
            }
            case "tp" -> {
                if (!(s instanceof Player p)) { plugin.messages().send(s, "general.players-only"); return; }
                Arena ar = needArena(a, 2);
                ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
                if (ap.inMatch()) { say(s, "<red>Not during a match."); return; }
                if (!ap.buildMode) { ap.buildMode = true; p.getInventory().clear(); p.setGameMode(GameMode.CREATIVE); say(s, "<yellow>Build mode enabled."); }
                p.teleport(ar.spawn(plugin.arenas().world(), 1));
            }
            case "setspawn" -> {
                if (!(s instanceof Player p)) { plugin.messages().send(s, "general.players-only"); return; }
                Arena ar = needArena(a, 2);
                int which = a.length > 3 && a[3].equals("2") ? 2 : 1;
                Location l = p.getLocation();
                if (l.getWorld() != plugin.arenas().world() || !ar.contains(l.getBlockX(), l.getBlockY(), l.getBlockZ())) { say(s, "<red>Stand inside the arena."); return; }
                ar.setSpawn(which, l);
                plugin.arenas().save();
                say(s, "<green>Spawn " + which + " of " + ar.name + " set.");
            }
            case "delete" -> {
                Arena ar = needArena(a, 2);
                if (!plugin.arenas().delete(ar, feedback(s))) say(s, "<red>Arena is in use.");
            }
            case "repaste" -> {
                Arena ar = needArena(a, 2);
                plugin.schematics().load(ar.source).whenComplete((l, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (err != null) { say(s, "<red>Source " + ar.source + " unavailable: " + root(err)); return; }
                    plugin.arenas().repaste(ar, l.grid(), feedback(s));
                }));
            }
            case "fallback" -> {
                if (a.length > 2) {
                    ArenaTag t = ArenaTag.parse(a[2]);
                    if (t == null) throw new IllegalArgumentException("Unknown tag: " + a[2]);
                    int copies = a.length > 3 ? Math.max(1, Math.min(20, Integer.parseInt(a[3]))) : plugin.cfg().fallbackCopies;
                    plugin.arenas().generateFallback(t, copies, feedback(s));
                    say(s, "<gray>Generating " + copies + " " + t.pretty + " fallback arena(s)…");
                } else {
                    plugin.arenas().generateMissingFallbacks(feedback(s));
                    say(s, "<gray>Generating fallback arenas for every tag without one…");
                }
            }
            default -> help(s);
        }
    }

    // ------------------------------------------------------------------ schematics

    private void schem(CommandSender s, String[] a) {
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        SchematicService svc = plugin.schematics();
        Consumer<String> fb = feedback(s);
        switch (sub) {
            case "list" -> {
                List<String> names = svc.names();
                say(s, "<gray>Library (" + names.size() + "): <white>" + (names.isEmpty() ? "-" : String.join(", ", names)));
                List<String> inc = svc.incomingFiles();
                if (!inc.isEmpty()) say(s, "<gray>Waiting in incoming/: <yellow>" + String.join(", ", inc));
            }
            case "browse" -> {
                if (!(s instanceof Player p)) { plugin.messages().send(s, "general.players-only"); return; }
                plugin.dialogs().schematicBrowser(p, null, null);
            }
            case "search" -> {
                String tag = null;
                List<String> words = new ArrayList<>();
                for (int i = 2; i < a.length; i++) {
                    if (a[i].equalsIgnoreCase("--tag") && i + 1 < a.length) tag = a[++i];
                    else words.add(a[i]);
                }
                String q = String.join(" ", words);
                if (q.isBlank()) throw new IllegalArgumentException("Usage: /apexpvp schem search <query> [--tag TAG]");
                if (s instanceof Player p) { plugin.dialogs().schematicBrowser(p, q, tag); return; }
                svc.search(q, tag).whenComplete((hits, err) -> {
                    if (err != null) { fb.accept("Search failed: " + root(err)); return; }
                    if (hits.isEmpty()) fb.accept("No results.");
                    for (SchematicService.Hit h : hits) {
                        if (h.loaded() == null) fb.accept(h.entry().id() + " — unavailable: " + h.error());
                        else fb.accept(h.entry().id() + " — " + h.loaded().report().summary() + " — " + h.loaded().grid().sizeX + "x" + h.loaded().grid().sizeY + "x"
                            + h.loaded().grid().sizeZ + " — tags " + String.join(",", h.loaded().suggestedTags()));
                    }
                });
            }
            case "fetch" -> {
                if (a.length < 4) throw new IllegalArgumentException("Usage: /apexpvp schem fetch <url-or-id> <name>");
                String name = SchematicService.safeName(a[3]);
                say(s, "<gray>Downloading " + a[2] + "…");
                svc.fetch(a[2], name).whenComplete((l, err) -> {
                    if (err != null) fb.accept("Fetch failed: " + root(err));
                    else fb.accept("Saved " + l.name() + " (" + l.report().summary() + ", sha256 " + l.sha256().substring(0, 12) + "…). Suggested tags: " + String.join(" ", l.suggestedTags()));
                });
            }
            case "import" -> {
                if (a.length < 3) throw new IllegalArgumentException("Usage: /apexpvp schem import <file in schematics/incoming/>");
                svc.importFile(a[2]).whenComplete((l, err) -> {
                    if (err != null) fb.accept("Import failed: " + root(err));
                    else fb.accept("Imported " + l.name() + " (" + l.report().summary() + "). Suggested tags: " + String.join(" ", l.suggestedTags()));
                });
            }
            case "score" -> {
                if (a.length < 3) throw new IllegalArgumentException("Usage: /apexpvp schem score <name>");
                svc.load(a[2]).whenComplete((l, err) -> {
                    if (err != null) { fb.accept("Could not load: " + root(err)); return; }
                    var r = l.report();
                    fb.accept(l.name() + ": " + r.summary() + " — symmetry " + r.symmetry() + "/25, footprint " + r.footprint() + "/25, palette " + r.palette()
                        + "/25, performance " + r.performance() + "/25 — " + l.grid().sizeX + "x" + l.grid().sizeY + "x" + l.grid().sizeZ);
                    for (String reason : r.reasons()) fb.accept(" • " + reason);
                    fb.accept("Suggested tags: " + String.join(" ", l.suggestedTags()));
                });
            }
            case "paste" -> paste(s, a, fb);
            default -> help(s);
        }
    }

    private void paste(CommandSender s, String[] a, Consumer<String> fb) {
        if (a.length < 5) throw new IllegalArgumentException("Usage: /apexpvp schem paste <name> <arena> <tags…> [--force]");
        String source = a[2];
        String arenaName = SchematicService.safeName(a[3]);
        if (plugin.arenas().nameTaken(arenaName)) throw new IllegalArgumentException("Arena " + arenaName + " already exists.");
        EnumSet<ArenaTag> tags = EnumSet.noneOf(ArenaTag.class);
        boolean force = false;
        for (int i = 4; i < a.length; i++) {
            if (a[i].equalsIgnoreCase("--force")) { force = true; continue; }
            ArenaTag t = ArenaTag.parse(a[i]);
            if (t == null) throw new IllegalArgumentException("Unknown tag: " + a[i] + " (use " + Arrays.toString(ArenaTag.values()) + ")");
            tags.add(t);
        }
        if (tags.isEmpty()) throw new IllegalArgumentException("Give at least one tag.");
        boolean forced = force;
        int min = plugin.cfg().minQualityScore;
        plugin.schematics().load(source).whenComplete((l, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) { fb.accept("Could not load " + source + ": " + root(err)); return; }
            int score = l.report().total();
            if (score < min && !forced) {
                fb.accept(l.name() + " scored " + l.report().summary() + ", below the minimum " + min + ". Fix it or add --force.");
                for (String r : l.report().reasons()) fb.accept(" • " + r);
                return;
            }
            fb.accept("Pasting " + l.name() + " (" + l.report().summary() + ") as " + arenaName + " " + tags + "…");
            plugin.arenas().create(arenaName, tags, l.grid(), l.name(), score, fb, ar -> {});
        }));
    }

    // ------------------------------------------------------------------ matches

    private void match(CommandSender s, String[] a) {
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        switch (sub) {
            case "list" -> {
                if (plugin.matches().active().isEmpty()) { say(s, "<gray>No matches running."); return; }
                for (Match m : plugin.matches().active())
                    say(s, "<white>#" + m.id + " <gray>" + m.kit.id + " · " + m.title() + " · " + m.state + " · " + m.score() + " · " + MatchManager.formatDuration(m.elapsedMillis()) + " · " + m.arena.name);
            }
            case "end" -> {
                if (a.length < 3) throw new IllegalArgumentException("Usage: /apexpvp match end <id>");
                Match m = plugin.matches().get(Long.parseLong(a[2].replace("#", "")));
                if (m == null) throw new IllegalArgumentException("No match #" + a[2]);
                plugin.matches().forceEnd(m);
                say(s, "<green>Match #" + m.id + " ended as a draw.");
            }
            default -> help(s);
        }
    }

    // ------------------------------------------------------------------ completion

    @Override
    public List<String> onTabComplete(CommandSender s, Command command, String label, String[] a) {
        if (!s.hasPermission("apexpvp.admin")) return List.of();
        List<String> out = new ArrayList<>();
        String first = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "";
        if (a.length == 1) out.addAll(List.of("reload", "setlobby", "build", "info", "jobs", "kit", "we", "worldedit", "arena", "schem", "match"));
        else if (first.equals("kit")) {
            if (a.length == 2) out.addAll(List.of("list", "admin", "save", "reset", "give"));
            else if (a.length == 3) out.addAll(plugin.kits().ids());
            else if (a.length == 4) for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        } else if (first.equals("we") || first.equals("worldedit")) {
            if (a.length == 2) out.addAll(List.of("pos1", "pos2", "set", "replace", "copy", "cut", "paste", "info", "clear"));
            else if (a.length == 3 && (a[1].equalsIgnoreCase("set") || a[1].equalsIgnoreCase("replace"))) {
                for (Material m : Material.values()) if (m.isBlock()) out.add(m.name().toLowerCase(Locale.ROOT));
            } else if (a.length == 4 && a[1].equalsIgnoreCase("replace")) {
                for (Material m : Material.values()) if (m.isBlock()) out.add(m.name().toLowerCase(Locale.ROOT));
            }
        } else if (first.equals("arena")) {
            if (a.length == 2) out.addAll(List.of("list", "info", "tp", "setspawn", "delete", "repaste", "fallback"));
            else if (a.length == 3 && a[1].equalsIgnoreCase("fallback")) for (ArenaTag t : ArenaTag.values()) out.add(t.name().toLowerCase(Locale.ROOT));
            else if (a.length == 3) plugin.arenas().all().forEach(ar -> out.add(ar.name));
            else if (a.length == 4 && a[1].equalsIgnoreCase("setspawn")) out.addAll(List.of("1", "2"));
        } else if (first.equals("schem") || first.equals("schematic")) {
            if (a.length == 2) out.addAll(List.of("list", "browse", "search", "fetch", "import", "score", "paste"));
            else if (a.length == 3 && (a[1].equalsIgnoreCase("score") || a[1].equalsIgnoreCase("paste"))) {
                out.addAll(plugin.schematics().names());
                for (ArenaTag t : ArenaTag.values()) out.add("builtin:" + t.name().toLowerCase(Locale.ROOT));
            } else if (a.length == 3 && a[1].equalsIgnoreCase("import")) out.addAll(plugin.schematics().incomingFiles());
            else if (a.length >= 5 && a[1].equalsIgnoreCase("paste")) {
                for (ArenaTag t : ArenaTag.values()) out.add(t.name().toLowerCase(Locale.ROOT));
                out.add("--force");
            } else if (a[1].equalsIgnoreCase("search") && a.length >= 3) {
                if (a[a.length - 2].equalsIgnoreCase("--tag")) for (ArenaTag t : ArenaTag.values()) out.add(t.name().toLowerCase(Locale.ROOT));
                else out.add("--tag");
            }
        } else if (first.equals("match")) {
            if (a.length == 2) out.addAll(List.of("list", "end"));
            else if (a.length == 3) plugin.matches().active().forEach(m -> out.add(String.valueOf(m.id)));
        }
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }
}
