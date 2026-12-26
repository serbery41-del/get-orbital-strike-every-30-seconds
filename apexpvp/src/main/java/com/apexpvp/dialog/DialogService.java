package com.apexpvp.dialog;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import com.apexpvp.arena.Arena;
import com.apexpvp.arena.ArenaTag;
import com.apexpvp.config.Messages;
import com.apexpvp.config.PlayerSettings;
import com.apexpvp.config.Visibility;
import com.apexpvp.duel.DuelRequest;
import com.apexpvp.duel.Party;
import com.apexpvp.gui.KitEditorGui;
import com.apexpvp.gui.MatchEndInventoryGui;
import com.apexpvp.kit.ArmorTrims;
import com.apexpvp.kit.Kit;
import com.apexpvp.kit.KitCategory;
import com.apexpvp.match.*;
import com.apexpvp.practice.PracticeDrill;
import com.apexpvp.practice.PracticeService;
import com.apexpvp.rank.Tier;
import com.apexpvp.schematic.SchematicService;
import com.apexpvp.schematic.BundledMaps;
import com.apexpvp.storage.KitRating;
import com.apexpvp.storage.LeaderboardEntry;
import com.apexpvp.storage.LeaderboardService;
import com.apexpvp.storage.ProfileData;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * Every menu except the kit editor and the inventory viewer is a native Paper dialog (spec section 2): queue categories,
 * queues, profile, leaderboard, party, duel request, spectate, schematic browser, settings, match end and kit editor
 * selection.
 */
public final class DialogService {
    private static final int W = 150, WIDE = 310, BODY = 300;
    private final ApexPvP plugin;
    private final Dialogs d;
    /** Party leader's chosen event kit (session-scoped; defaults to their last kit). */
    private final Map<UUID, String> partyKits = new HashMap<>();

    public DialogService(ApexPvP plugin) {
        this.plugin = plugin;
        this.d = new Dialogs(plugin);
    }

    private static Component mm(String s) { return Messages.mm(s); }

    private static String plain(String mini) { return PlainTextComponentSerializer.plainText().serialize(Messages.mm(mini)); }

    private ActionButton close(Player p) { return d.button(p, mm("<gray>Close"), null, 100, (pl, v) -> pl.closeDialog()); }

    private static DialogBody text(String mini) { return DialogBody.plainMessage(mm(mini), BODY); }

    private ApexPlayer ap(Player p) { return plugin.profiles().get(p.getUniqueId()); }

    // =================================================================== queues

    public void queueCategories(Player p, boolean ranked) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        if (ap.inMatch()) { plugin.messages().send(p, "queue.busy"); return; }
        List<ActionButton> buttons = new ArrayList<>();
        for (KitCategory c : KitCategory.values()) {
            List<Kit> kits = kits(c, ranked);
            if (kits.isEmpty()) continue;
            int queued = 0, fighting = 0;
            for (Kit k : kits) { queued += plugin.queues().size(k, ranked); fighting += plugin.matches().fighting(k); }
            buttons.add(d.button(p, mm(c.colour + "<bold>" + c.pretty), mm("<gray>" + kits.size() + " kits\n<gray>Queued: <white>" + queued + "\n<gray>Fighting: <white>" + fighting),
                W, (pl, v) -> queue(pl, ranked, c)));
        }
        if (ap.queueEntry() != null) buttons.add(d.button(p, mm("<red>Leave queue"), null, W, (pl, v) -> { plugin.queues().leave(ap(pl), true); pl.closeDialog(); }));
        buttons.add(d.button(p, mm(ranked ? "<aqua>Casual queues" : "<gold>Ranked queues"), null, W, (pl, v) -> queueCategories(pl, !ranked)));
        buttons.add(d.button(p, mm("<yellow>Leaderboards"), null, W, (pl, v) -> leaderboard(pl, LeaderboardService.WINS)));
        buttons.add(d.button(p, mm(mapLabel(ap)), mm("<gray>Preferred map for queues, duels and practice.\n<gray>Used whenever an arena of that map is free."), W,
            (pl, v) -> mapPicker(pl, ranked, null)));
        List<DialogBody> body = List.of(text(ranked
            ? "<gray>Ranked 1v1: one Elo change per match. Placement: <white>" + plugin.cfg().placementMatches + "</white> games."
            : "<gray>Casual 1v1: no rating change. Pick a category."));
        p.showDialog(d.multi(mm(ranked ? "<gold><bold>Ranked Queue" : "<aqua><bold>Casual Queue"), body, List.of(), buttons, 2, close(p)));
    }

    private List<Kit> kits(KitCategory c, boolean ranked) {
        List<Kit> out = new ArrayList<>();
        for (Kit k : plugin.kits().byCategory(c)) if (!ranked || k.ranked) out.add(k);
        return out;
    }

    public void queue(Player p, boolean ranked, KitCategory c) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        List<ActionButton> buttons = new ArrayList<>();
        for (Kit k : kits(c, ranked)) {
            int queued = plugin.queues().size(k, ranked), fighting = plugin.matches().fighting(k);
            KitRating r = ap.profile().rating(k.id, plugin.cfg().defaultElo);
            boolean arenas = plugin.arenas().count(k) > 0;
            String tip = "<gray>" + k.description + "\n\n<gray>Queued: <white>" + queued + "  <gray>Fighting: <white>" + fighting
                + (ranked ? "\n<gray>Your rating: " + r.tier().mini() + " <white>" + r.elo + (r.games < plugin.cfg().placementMatches ? " <dark_gray>(placement " + r.games + "/" + plugin.cfg().placementMatches + ")" : "") : "")
                + (arenas ? "" : "\n<red>No arena for this kit yet");
            String label = k.displayName + (queued > 0 ? " <dark_gray>(" + queued + ")" : "");
            buttons.add(d.button(p, mm(label), mm(tip), W, (pl, v) -> {
                String err = plugin.queues().join(ap(pl), k, ranked);
                if (err != null) plugin.messages().send(pl, err);
                pl.closeDialog();
            }));
        }
        buttons.add(d.button(p, mm(mapLabel(ap)), mm("<gray>Preferred map for queues, duels and practice."), W, (pl, v) -> mapPicker(pl, ranked, c)));
        buttons.add(d.button(p, mm("<gray>← Back"), null, W, (pl, v) -> queueCategories(pl, ranked)));
        p.showDialog(d.multi(mm(c.colour + "<bold>" + c.pretty + (ranked ? " · Ranked" : " · Casual")),
            List.of(text("<gray>Choose a kit. Hover for details.")), List.of(), buttons, 2, close(p)));
    }


    // =================================================================== map selection

    private String mapLabel(ApexPlayer ap) {
        if (ap.preferredMap == null) return "<gray>Map: <white>Random";
        String disp = ap.preferredMap;
        for (BundledMaps.Entry e : BundledMaps.MAPS) if (e.mapId().equalsIgnoreCase(ap.preferredMap)) { disp = e.display(); break; }
        return "<aqua>Map: <white>" + disp;
    }

    /** Lets the player pick a preferred map; {@code ArenaManager.reserve} matches it against arena names (bundled arenas are named by map id). */
    public void mapPicker(Player p, boolean ranked, KitCategory c) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        Kit last = ap.lastKit == null ? null : plugin.kits().get(ap.lastKit);
        List<BundledMaps.Entry> maps = new ArrayList<>();
        for (BundledMaps.Entry e : BundledMaps.MAPS) {
            ArenaTag tag = ArenaTag.parse(e.tag());
            if (last == null || (tag != null && last.arenaTags.contains(tag))) maps.add(e);
        }
        if (maps.isEmpty()) maps.addAll(BundledMaps.MAPS);
        List<ActionButton> buttons = new ArrayList<>();
        String cur = ap.preferredMap;
        buttons.add(d.button(p, mm(cur == null ? "<green>✓ Random map" : "<gray>Random map"),
            mm("<gray>Matchmaking picks any arena that fits the kit."), W, (pl, v) -> {
                ap(pl).preferredMap = null;
                plugin.messages().send(pl, "map.cleared");
                mapPicker(pl, ranked, c);
            }));
        for (BundledMaps.Entry e : maps) {
            boolean sel = cur != null && e.mapId().equalsIgnoreCase(cur);
            ArenaTag tag = ArenaTag.parse(e.tag());
            int ready = tag == null ? 0 : plugin.arenas().count(tag);
            String tip = "<gray>Tag: <white>" + (tag == null ? e.tag() : tag.pretty) + "</white>\n<gray>Arenas ready: <white>" + ready + "</white>";
            buttons.add(d.button(p, mm((sel ? "<green>✓ " : "<white>") + e.display()), mm(tip), W, (pl, v) -> {
                ap(pl).preferredMap = e.mapId();
                plugin.messages().send(pl, "map.set", Messages.p("map", e.display()));
                mapPicker(pl, ranked, c);
            }));
        }
        buttons.add(d.button(p, mm("<gray>← Back"), null, W, (pl, v) -> {
            if (c != null) queue(pl, ranked, c); else queueCategories(pl, ranked);
        }));
        String note = "<gray>Preferred map for queues, duels and practice — used whenever an arena of that map is free, otherwise a random arena is picked."
            + (last == null ? "" : "\n<gray>Showing maps for your last kit (<white>" + plain(last.displayName) + "</white>). Any other map works too: <white>/map</white> followed by a map id.");
        p.showDialog(d.multi(mm("<aqua><bold>Select map"), List.of(text(note)), List.of(), buttons, 2, close(p)));
    }

    // =================================================================== profile & leaderboard

    public void profile(Player viewer, ProfileData t) {
        int def = plugin.cfg().defaultElo;
        int g = t.globalElo(def);
        Tier gt = Tier.of(g);
        List<DialogBody> body = new ArrayList<>();
        ItemStack head = ItemStack.of(Material.PLAYER_HEAD);
        head.editMeta(SkullMeta.class, m -> m.setOwningPlayer(Bukkit.getOfflinePlayer(t.uuid)));
        body.add(DialogBody.item(head).showTooltip(false).description(DialogBody.plainMessage(
            mm("<white><bold>" + t.name + "</bold>\n" + gt.mini() + " <gray>· Global Elo <white>" + g), 250)).build());
        body.add(text("<gray>Wins <green>" + t.wins + "</green> · Losses <red>" + t.losses + "</red> · Matches <white>" + t.matches
            + "\n<gray>Kills <white>" + t.kills + "</white> · Deaths <white>" + t.deaths + "</white> · K/D <white>" + String.format(Locale.ROOT, "%.2f", t.kdr())
            + "\n<gray>Win streak <white>" + t.streak + "</white> · Best <gold>" + t.bestStreak));
        List<KitRating> played = new ArrayList<>(t.ratings.values());
        played.removeIf(r -> r.games == 0);
        played.sort(Comparator.comparingInt((KitRating r) -> r.elo).reversed());
        if (played.isEmpty()) body.add(text("<dark_gray>No ranked games yet."));
        else {
            StringBuilder sb = new StringBuilder("<gray><bold>Kit ratings</bold>");
            int shown = 0;
            for (KitRating r : played) {
                if (shown++ >= 12) { sb.append("\n<dark_gray>+").append(played.size() - 12).append(" more"); break; }
                Kit k = plugin.kits().get(r.kitId);
                sb.append("\n").append(k == null ? "<white>" + r.kitId : k.displayName).append(" <dark_gray>» ").append(r.tier().mini()).append(" <white>").append(r.elo)
                    .append(" <dark_gray>(").append(r.wins).append("W ").append(r.losses).append("L")
                    .append(r.games < plugin.cfg().placementMatches ? ", placement" : "").append(r.shield > 0 ? ", shield " + r.shield : "").append(")");
            }
            body.add(text(sb.toString()));
        }
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(viewer, mm("<yellow>Leaderboards"), null, W, (pl, v) -> leaderboard(pl, LeaderboardService.WINS)));
        buttons.add(d.button(viewer, mm("<aqua>Tier list"), null, W, (pl, v) -> tiers(pl)));
        Player online = Bukkit.getPlayer(t.uuid);
        if (online != null && !online.equals(viewer)) buttons.add(d.button(viewer, mm("<red>Duel " + t.name), null, W, (pl, v) -> duelRequest(pl, online)));
        if (online != null && online.equals(viewer)) buttons.add(d.button(viewer, mm("<green>Settings"), null, W, (pl, v) -> settings(pl)));
        viewer.showDialog(d.multi(mm("<gradient:#ff5f6d:#ffc371><bold>Profile"), body, List.of(), buttons, 2, close(viewer)));
    }

    public void tiers(Player p) {
        StringBuilder sb = new StringBuilder();
        Tier[] all = Tier.values();
        for (int i = all.length - 1; i >= 0; i--) sb.append(all[i].mini()).append(" <dark_gray>» <gray>").append(all[i].range()).append(i > 0 ? "\n" : "");
        List<DialogBody> body = List.of(text(sb.toString()), text("<gray>Placement: first <white>" + plugin.cfg().placementMatches + "</white> games at K=" + plugin.cfg().kPlacement
            + ". Then K=" + plugin.cfg().kLow + " (tiers 3–5) and K=" + plugin.cfg().kHigh + " (tiers 1–2).\n<gray>After a promotion you are shielded for <white>"
            + plugin.cfg().shieldLosses + "</white> losses. Tier 2+ decays after <white>" + plugin.cfg().decayGraceDays + "</white> idle days."));
        p.showDialog(d.notice(mm("<aqua><bold>Tiers"), body, d.button(p, mm("<gray>OK"), null, 100, (pl, v) -> pl.closeDialog())));
    }

    public void leaderboard(Player p, String key) {
        plugin.leaderboards().top(key).thenAccept(rows -> {
            if (!p.isOnline()) return;
            Kit kit = LeaderboardService.WINS.equals(key) ? null : plugin.kits().get(key);
            StringBuilder sb = new StringBuilder();
            if (rows.isEmpty()) sb.append("<dark_gray>Nobody here yet.");
            int i = 0;
            for (LeaderboardEntry e : rows) {
                i++;
                String place = i == 1 ? "<gold>#1" : i == 2 ? "<#c0c0c0>#2" : i == 3 ? "<#cd7f32>#3" : "<gray>#" + i;
                sb.append(place).append(" <white>").append(e.name()).append(" <dark_gray>» ");
                if (kit == null) sb.append("<green>").append(e.value()).append(" wins");
                else sb.append(Tier.of(e.value()).mini()).append(" <white>").append(e.value());
                sb.append(" <dark_gray>(").append(e.wins()).append("W ").append(e.losses()).append("L)");
                if (i < rows.size()) sb.append("\n");
            }
            List<SingleOptionDialogInput.OptionEntry> opts = new ArrayList<>();
            opts.add(SingleOptionDialogInput.OptionEntry.create(LeaderboardService.WINS.substring(1), mm("<green>Total wins"), kit == null));
            for (Kit k : plugin.kits().all()) {
                if (!k.ranked) continue;
                opts.add(SingleOptionDialogInput.OptionEntry.create(k.id, mm(k.displayName), kit == k));
            }
            List<DialogInput> inputs = List.of(DialogInput.singleOption("board", mm("<gray>Board"), opts).width(WIDE).build());
            List<ActionButton> buttons = List.of(
                d.button(p, mm("<yellow>Show"), null, W, (pl, v) -> {
                    String sel = v.getText("board");
                    leaderboard(pl, sel == null || sel.equals("wins") ? LeaderboardService.WINS : sel);
                }),
                d.button(p, mm("<aqua>My profile"), null, W, (pl, v) -> profile(pl, ap(pl).profile())));
            String title = kit == null ? "<green><bold>Top wins" : "<gold><bold>Top " + plain(kit.displayName);
            p.showDialog(d.multi(mm(title), List.of(text(sb.toString())), inputs, buttons, 2, close(p)));
        });
    }

    // =================================================================== party

    public void party(Player p) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        Party party = ap.party();
        List<DialogBody> body = new ArrayList<>();
        List<DialogInput> inputs = new ArrayList<>();
        List<ActionButton> buttons = new ArrayList<>();
        if (party == null) {
            body.add(text("<gray>You are not in a party. Create one, or invite someone and a party is created for you."));
            inputs.add(DialogInput.text("player", mm("<gray>Player name")).width(WIDE).maxLength(16).build());
            buttons.add(d.button(p, mm("<green>Create party"), null, W, (pl, v) -> { plugin.parties().create(ap(pl)); party(pl); }));
            buttons.add(d.button(p, mm("<aqua>Invite"), null, W, (pl, v) -> invite(pl, v)));
        } else {
            boolean leader = party.isLeader(ap.uuid());
            StringBuilder sb = new StringBuilder("<gray>Members <white>" + party.size() + "/" + plugin.cfg().partyMaxSize + "\n");
            for (UUID u : party.members()) {
                Player m = Bukkit.getPlayer(u);
                ApexPlayer ma = plugin.profiles().get(u);
                String state = m == null ? "<dark_gray>offline" : ma != null && ma.inMatch() ? "<red>fighting" : "<green>idle";
                sb.append(party.isLeader(u) ? "<gold>★ " : "<gray>• ").append("<white>").append(plugin.parties().nameOf(u)).append(" <dark_gray>(").append(state).append("<dark_gray>)\n");
            }
            body.add(text(sb.toString().trim()));
            ApexPlayer leaderAp = plugin.profiles().get(party.leader());
            Kit shown = leaderAp == null ? null : partyKit(leaderAp);
            if (shown != null) body.add(text("<gray>Event kit: " + shown.displayName + " <dark_gray>(" + plugin.arenas().count(shown) + " arenas)"));
            if (leader) {
                inputs.add(DialogInput.text("player", mm("<gray>Player name (invite / kick / leader / party duel)")).width(WIDE).maxLength(16).build());
                Kit pk = partyKit(ap);
                buttons.add(d.button(p, mm("<white>Kit: " + (pk == null ? "<dark_gray>none" : pk.displayName)),
                    mm(pk == null ? "<gray>No kit available" : "<gray>" + pk.description + "\n<aqua>Click to browse kits by category"),
                    W, (pl, v) -> partyKitCategories(pl)));
                buttons.add(d.button(p, mm("<aqua>Invite"), null, W, this::invite));
                buttons.add(d.button(p, mm("<red>Kick"), null, W, (pl, v) -> { String n = v.getText("player"); if (n != null && !n.isBlank()) plugin.parties().kick(ap(pl), n.trim()); party(pl); }));
                String pkName = pk == null ? "-" : plain(pk.displayName);
                buttons.add(d.button(p, mm("<yellow>Split fight"), mm("<gray>Kit <white>" + pkName + "\n<gray>Two random halves fight"), W, (pl, v) -> event(pl, v, false)));
                buttons.add(d.button(p, mm("<gold>FFA"), mm("<gray>Kit <white>" + pkName + "\n<gray>Everyone for themselves"), W, (pl, v) -> event(pl, v, true)));
                buttons.add(d.button(p, mm("<light_purple>Duel party"), mm("<gray>Challenge another party's leader"), W, (pl, v) -> {
                    String n = v.getText("player");
                    Player t = n == null ? null : Bukkit.getPlayerExact(n.trim());
                    if (t == null) { plugin.messages().send(pl, "general.player-not-found", Messages.p("player", n == null ? "" : n)); return; }
                    Kit k = partyKit(ap(pl));
                    if (k == null) return;
                    plugin.duels().send(ap(pl), t, k, MatchFormat.BO1, null);
                }));
                buttons.add(d.button(p, mm("<white>Make leader"), null, W, (pl, v) -> { String n = v.getText("player"); if (n != null && !n.isBlank()) plugin.parties().transfer(ap(pl), n.trim()); party(pl); }));
                buttons.add(d.button(p, mm("<dark_red>Disband"), null, W, (pl, v) -> { plugin.parties().disband(ap(pl)); pl.closeDialog(); }));
            } else {
                buttons.add(d.button(p, mm("<red>Leave party"), null, W, (pl, v) -> { plugin.parties().leave(ap(pl), false); pl.closeDialog(); }));
            }
        }
        p.showDialog(d.multi(mm("<light_purple><bold>Party"), body, inputs, buttons, 2, close(p)));
    }

    private void invite(Player pl, DialogResponseView v) {
        String n = v.getText("player");
        Player t = n == null ? null : Bukkit.getPlayerExact(n.trim());
        if (t == null) { plugin.messages().send(pl, "general.player-not-found", Messages.p("player", n == null ? "" : n)); return; }
        plugin.parties().invite(ap(pl), t);
        party(pl);
    }

    private void event(Player pl, DialogResponseView v, boolean ffa) {
        Kit k = partyKit(ap(pl));
        if (k == null) { plugin.messages().send(pl, "kit.unknown", Messages.p("kit", "")); return; }
        pl.closeDialog();
        plugin.parties().startEvent(ap(pl), k, ffa);
    }

    /** The kit party events will use: the leader's picker choice, else their last kit, else the first kit. */
    private Kit partyKit(ApexPlayer ap) {
        if (ap == null) return null;
        String id = partyKits.get(ap.uuid());
        if (id != null && plugin.kits().get(id) != null) return plugin.kits().get(id);
        if (ap.lastKit != null && plugin.kits().get(ap.lastKit) != null) return plugin.kits().get(ap.lastKit);
        for (Kit k : plugin.kits().all()) return k;
        return null;
    }

    /** Party kit picker, step 1: pick a category (with a shortcut to your last kit). */
    public void partyKitCategories(Player p) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        Kit cur = partyKit(ap);
        List<DialogBody> body = new ArrayList<>();
        body.add(text(cur == null ? "<gray>Pick a kit for party events."
            : "<gray>Current party kit: " + cur.displayName + "\n<dark_gray>" + cur.description));
        List<ActionButton> buttons = new ArrayList<>();
        if (ap.lastKit != null && plugin.kits().get(ap.lastKit) != null && (cur == null || !ap.lastKit.equals(cur.id))) {
            Kit last = plugin.kits().get(ap.lastKit);
            buttons.add(d.button(p, mm("<yellow>★ Last kit: " + last.displayName), mm("<gray>" + last.description),
                W, (pl, v) -> { partyKits.put(pl.getUniqueId(), last.id); party(pl); }));
        }
        for (KitCategory c : KitCategory.values()) {
            List<Kit> kits = plugin.kits().byCategory(c);
            if (kits.isEmpty()) continue;
            boolean hasCurrent = cur != null && cur.category == c;
            buttons.add(d.button(p, mm(c.colour + "<bold>" + c.pretty + (hasCurrent ? " <green>●" : "")),
                mm("<gray>" + kits.size() + " kits"), W, (pl, v) -> partyKitList(pl, c)));
        }
        buttons.add(d.button(p, mm("<gray>← Back to party"), null, W, (pl, v) -> party(pl)));
        p.showDialog(d.multi(mm("<light_purple><bold>Party kit"), body, List.of(), buttons, 2, close(p)));
    }

    /** Party kit picker, step 2: kits in a category, with descriptions, tags and arena counts. */
    public void partyKitList(Player p, KitCategory c) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        Kit cur = partyKit(ap);
        List<ActionButton> buttons = new ArrayList<>();
        for (Kit k : plugin.kits().byCategory(c)) {
            boolean sel = cur != null && cur.id.equals(k.id);
            int arenas = plugin.arenas().count(k);
            StringBuilder tags = new StringBuilder();
            for (ArenaTag t : k.arenaTags) {
                if (tags.length() > 0) tags.append(", ");
                tags.append(t.name().toLowerCase(Locale.ROOT));
            }
            String tip = "<gray>" + k.description + "\n<gray>" + c.pretty + " · Tags: <white>" + tags
                + "\n<gray>Arenas: <white>" + arenas + (arenas == 0 ? " <red>(none yet)" : "") + (sel ? "\n<green>● Current party kit" : "");
            buttons.add(d.button(p, mm(k.displayName + (sel ? " <green>●" : "")), mm(tip),
                W, (pl, v) -> { partyKits.put(pl.getUniqueId(), k.id); party(pl); }));
        }
        buttons.add(d.button(p, mm("<gray>← Categories"), null, W, (pl, v) -> partyKitCategories(pl)));
        p.showDialog(d.multi(mm(c.colour + "<bold>" + c.pretty + " · Party kit"),
            List.of(text("<gray>Pick the kit for split fights, FFA and party duels.")), List.of(), buttons, 2, close(p)));
    }

    private List<SingleOptionDialogInput.OptionEntry> kitOptions(String selected, boolean rankedOnly) {
        List<SingleOptionDialogInput.OptionEntry> opts = new ArrayList<>();
        boolean first = true;
        for (Kit k : plugin.kits().all()) {
            if (rankedOnly && !k.ranked) continue;
            boolean sel = selected == null ? first : k.id.equals(selected);
            opts.add(SingleOptionDialogInput.OptionEntry.create(k.id, mm(k.displayName), sel));
            first = false;
        }
        return opts;
    }

    // =================================================================== duels

    /** Pick kit, format and arena, then send the challenge. */
    public void duelRequest(Player p, Player target) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        List<SingleOptionDialogInput.OptionEntry> formats = new ArrayList<>();
        for (MatchFormat f : MatchFormat.values()) formats.add(SingleOptionDialogInput.OptionEntry.create(f.name().toLowerCase(Locale.ROOT), mm("<white>" + f.name()), f == MatchFormat.BO1));
        List<SingleOptionDialogInput.OptionEntry> arenas = new ArrayList<>();
        arenas.add(SingleOptionDialogInput.OptionEntry.create("random", mm("<gray>Random arena"), true));
        List<Arena> sorted = new ArrayList<>(plugin.arenas().all());
        sorted.sort(Comparator.comparing(a -> a.name));
        for (Arena a : sorted) {
            if (arenas.size() >= 40) break;
            arenas.add(SingleOptionDialogInput.OptionEntry.create(a.name, mm("<white>" + a.name + " <dark_gray>" + a.tags), false));
        }
        List<DialogInput> inputs = List.of(
            DialogInput.singleOption("kit", mm("<gray>Kit"), kitOptions(ap.lastKit, false)).width(WIDE).build(),
            DialogInput.singleOption("format", mm("<gray>Format"), formats).width(WIDE).build(),
            DialogInput.singleOption("arena", mm("<gray>Arena"), arenas).width(WIDE).build());
        List<ActionButton> buttons = List.of(d.button(p, mm("<green><bold>Send duel"), null, W, (pl, v) -> {
            Kit k = plugin.kits().get(v.getText("kit"));
            if (k == null) return;
            MatchFormat f = MatchFormat.parse(v.getText("format"), MatchFormat.BO1);
            String arena = v.getText("arena");
            if ("random".equals(arena)) arena = null;
            Player t = Bukkit.getPlayer(target.getUniqueId());
            if (t == null) { plugin.messages().send(pl, "general.player-not-found", Messages.p("player", target.getName())); return; }
            pl.closeDialog();
            plugin.duels().send(ap(pl), t, k, f, arena);
        }));
        p.showDialog(d.multi(mm("<red><bold>Duel " + target.getName()), List.of(text("<gray>Choose how you want to fight <white>" + target.getName() + "</white>.")),
            inputs, buttons, 1, close(p)));
    }

    /** Lists incoming challenges with Accept / Decline. */
    public void duelRequests(Player p) {
        Collection<DuelRequest> reqs = plugin.duels().incoming(p.getUniqueId());
        if (reqs.isEmpty()) { plugin.messages().send(p, "duel.no-request"); return; }
        List<ActionButton> buttons = new ArrayList<>();
        for (DuelRequest r : reqs) {
            long secs = Math.max(0, (r.expiresAt() - System.currentTimeMillis()) / 1000);
            String tip = "<gray>" + plain(r.kit().displayName) + " · " + r.format().name() + (r.partyDuel() ? " · party" : "") + "\n<gray>Expires in " + secs + "s";
            buttons.add(d.button(p, mm("<green>Accept " + r.senderName()), mm(tip), W, (pl, v) -> { pl.closeDialog(); plugin.duels().accept(ap(pl), r.senderName()); }));
            buttons.add(d.button(p, mm("<red>Decline"), null, W, (pl, v) -> { plugin.duels().decline(ap(pl), r.senderName()); duelRequestsOrClose(pl); }));
        }
        p.showDialog(d.multi(mm("<red><bold>Duel requests"), List.of(text("<gray>Hover a request for its kit and format.")), List.of(), buttons, 2, close(p)));
    }

    private void duelRequestsOrClose(Player p) {
        if (plugin.duels().incoming(p.getUniqueId()).isEmpty()) p.closeDialog(); else duelRequests(p);
    }

    // =================================================================== spectate

    public void spectate(Player p) {
        List<ActionButton> buttons = new ArrayList<>();
        for (Match m : plugin.matches().active()) {
            if (m.state == MatchState.ENDING || m.state == MatchState.FINISHED) continue;
            if (buttons.size() >= 40) break;
            String tip = "<gray>" + m.type.pretty + " · " + m.format.name() + "\n<gray>Arena: <white>" + m.arena.name + "\n<gray>Score: <white>" + m.score()
                + "\n<gray>Time: <white>" + MatchManager.formatDuration(m.elapsedMillis()) + "\n<gray>Spectators: <white>" + m.spectators.size();
            buttons.add(d.button(p, mm(m.kit.displayName + " <white>" + m.title()), mm(tip), WIDE, (pl, v) -> {
                Match live = plugin.matches().get(m.id);
                ApexPlayer a = ap(pl);
                if (live == null || a == null) { plugin.messages().send(pl, "spectate.ended"); return; }
                if (a.inMatch()) { plugin.messages().send(pl, "queue.busy"); return; }
                pl.closeDialog();
                plugin.matches().addSpectator(a, live);
                plugin.lobby().giveSpectatorItems(pl);
            }));
        }
        if (buttons.isEmpty()) buttons.add(d.label(mm("<dark_gray>No matches right now"), WIDE));
        buttons.add(d.button(p, mm("<gray>Refresh"), null, WIDE, (pl, v) -> spectate(pl)));
        p.showDialog(d.multi(mm("<aqua><bold>Spectate"), List.of(text("<gray>Pick a match to watch. You are invisible to the fighters.")),
            List.of(), buttons, 1, close(p)));
    }

    // =================================================================== settings

    public void settings(Player p) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        PlayerSettings s = ap.settings();
        List<DialogInput> inputs = new ArrayList<>();
        if (plugin.cfg().healthIndicatorsEnabled) inputs.add(bool("hi", "Health indicators under names", s.healthIndicators));
        inputs.add(bool("ab", "Action bar HP and combo", s.actionBar));
        inputs.add(bool("dn", "Damage numbers", s.damageNumbers));
        inputs.add(bool("th", "Tab list hearts", s.tablistHp));
        if (plugin.cfg().fastCrystalEnabled && plugin.cfg().fastCrystalToggleable) inputs.add(bool("fc", "Fast Crystal", s.fastCrystal));
        inputs.add(bool("sb", "Sidebar", s.sidebar));
        inputs.add(bool("dr", "Duel requests", s.duelRequests));
        inputs.add(bool("pi", "Party invites", s.partyInvites));
        inputs.add(bool("pm", "Private messages", s.privateMessages));
        inputs.add(bool("so", "Sounds", s.sounds));
        inputs.add(bool("ke", "Kill effects", s.killEffects));
        inputs.add(bool("ar", "Match-end menu automatically", s.autoRematchPrompt));
        List<SingleOptionDialogInput.OptionEntry> vis = new ArrayList<>();
        for (Visibility v : Visibility.values()) vis.add(SingleOptionDialogInput.OptionEntry.create(v.name().toLowerCase(Locale.ROOT), mm("<white>" + v.pretty()), v == s.lobbyVisibility));
        inputs.add(DialogInput.singleOption("lv", mm("<gray>Lobby players"), vis).width(WIDE).build());
        float ping = s.maxPing == 0 ? 325f : s.maxPing;
        inputs.add(DialogInput.numberRange("mp", mm("<gray>Max opponent ping (325 = Unlimited)"), 50f, 325f).width(WIDE).step(25f).initial(ping)
            .labelFormat("%s: %s ms").build());
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, mm("<green><bold>Save"), null, W, (pl, v) -> saveSettings(pl, v)));
        buttons.add(d.button(p, mm("<aqua>Armor Trims"), mm("<gray>Current: <white>" + ArmorTrims.describe(s.trimMaterial, s.trimPattern)
            + "\n<gray>Trim material + pattern stamped on your kit armor before every game"), W, (pl, v) -> armorTrims(pl)));
        buttons.add(d.button(p, mm("<gold>Server defaults"), mm("<gray>Reset every toggle to the server default"), W, (pl, v) -> {
                ApexPlayer a = ap(pl);
                a.settings().copyFrom(plugin.cfg().defaults);
                plugin.profiles().saveSettings(a);
                plugin.display().applySettings(pl, a);
                plugin.lobby().refreshVisibility();
                plugin.messages().send(pl, "settings.reset");
                settings(pl);
            }));
        p.showDialog(d.multi(mm("<green><bold>Settings"), List.of(text("<gray>Changes apply immediately and are saved to your profile.")), inputs, buttons, 2, close(p)));
    }

    private DialogInput bool(String key, String label, boolean value) {
        return DialogInput.bool(key, mm("<white>" + label)).initial(value).build();
    }

    private void saveSettings(Player p, DialogResponseView v) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        PlayerSettings s = ap.settings();
        s.healthIndicators = b(v, "hi", s.healthIndicators);
        s.actionBar = b(v, "ab", s.actionBar);
        s.damageNumbers = b(v, "dn", s.damageNumbers);
        s.tablistHp = b(v, "th", s.tablistHp);
        s.fastCrystal = b(v, "fc", s.fastCrystal);
        s.sidebar = b(v, "sb", s.sidebar);
        s.duelRequests = b(v, "dr", s.duelRequests);
        s.partyInvites = b(v, "pi", s.partyInvites);
        s.privateMessages = b(v, "pm", s.privateMessages);
        s.sounds = b(v, "so", s.sounds);
        s.killEffects = b(v, "ke", s.killEffects);
        s.autoRematchPrompt = b(v, "ar", s.autoRematchPrompt);
        String lv = v.getText("lv");
        if (lv != null) s.lobbyVisibility = Visibility.parse(lv, s.lobbyVisibility);
        Float mp = v.getFloat("mp");
        if (mp != null) s.maxPing = mp >= 324f ? 0 : PlayerSettings.clampPing(Math.round(mp));
        s.markDirty();
        plugin.profiles().saveSettings(ap);
        plugin.display().applySettings(p, ap);
        plugin.lobby().refreshVisibility();
        plugin.messages().send(p, "settings.saved");
        p.closeDialog();
    }

    private static boolean b(DialogResponseView v, String key, boolean def) {
        Boolean x = v.getBoolean(key);
        return x == null ? def : x;
    }

    // =================================================================== armor trims

    public void armorTrims(Player p) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        PlayerSettings s = ap.settings();
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, mm("<white>Trim material"), mm("<gray>Current: <white>" + orNone(s.trimMaterial)), W, (pl, v) -> trimMaterials(pl)));
        buttons.add(d.button(p, mm("<white>Trim pattern"), mm("<gray>Current: <white>" + orNone(s.trimPattern)), W, (pl, v) -> trimPatterns(pl)));
        buttons.add(d.button(p, mm("<gold>Randomize trim"), mm("<gray>A random material + pattern combo"), W, (pl, v) -> {
            setTrim(pl, ArmorTrims.keyOf(ArmorTrims.randomMaterial()), ArmorTrims.keyOf(ArmorTrims.randomPattern()));
            armorTrims(pl);
        }));
        buttons.add(d.button(p, mm("<red>Clear trim"), mm("<gray>Back to plain, untrimmed kit armor"), W, (pl, v) -> {
            setTrim(pl, null, null);
            armorTrims(pl);
        }));
        buttons.add(d.button(p, mm("<gray>← Back"), null, W, (pl, v) -> settings(pl)));
        List<DialogBody> body = List.of(
            text("<gray>Your current trim: <white><bold>" + ArmorTrims.describe(s.trimMaterial, s.trimPattern)),
            text("<gray>Pick a material and a pattern — the trim is stamped on your kit armor automatically "
                + "before every game (duels, ranked, parties). Cosmetic only; armor stats never change."));
        p.showDialog(d.multi(mm("<aqua><bold>Armor Trims"), body, List.of(), buttons, 2, close(p)));
    }

    public void trimMaterials(Player p) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        String current = ArmorTrims.clean(ap.settings().trimMaterial);
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, mm(current == null ? "<green>None <dark_gray>(current)" : "<white>None"),
            mm("<gray>No trim material (plain armor)"), W, (pl, v) -> {
                setTrim(pl, null, ap.settings().trimPattern);
                trimPatterns(pl);
            }));
        for (TrimMaterial m : ArmorTrims.materials()) {
            String key = ArmorTrims.keyOf(m);
            boolean sel = key.equals(current);
            buttons.add(d.button(p, mm((sel ? "<green>" : "<white>") + ArmorTrims.pretty(key) + (sel ? " <dark_gray>(current)" : "")),
                mm("<gray>Trim material"), W, (pl, v) -> {
                    setTrim(pl, key, ap.settings().trimPattern);
                    trimPatterns(pl);
                }));
        }
        buttons.add(d.button(p, mm("<gray>← Back"), null, W, (pl, v) -> armorTrims(pl)));
        p.showDialog(d.multi(mm("<aqua><bold>Trim Material"),
            List.of(text("<gray>Choose a trim material, then pick a pattern.")), List.of(), buttons, 2, close(p)));
    }

    public void trimPatterns(Player p) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        String current = ArmorTrims.clean(ap.settings().trimPattern);
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(d.button(p, mm(current == null ? "<green>None <dark_gray>(current)" : "<white>None"),
            mm("<gray>No trim pattern (plain armor)"), W, (pl, v) -> {
                setTrim(pl, ap.settings().trimMaterial, null);
                armorTrims(pl);
            }));
        for (TrimPattern t : ArmorTrims.patterns()) {
            String key = ArmorTrims.keyOf(t);
            boolean sel = key.equals(current);
            buttons.add(d.button(p, mm((sel ? "<green>" : "<white>") + ArmorTrims.pretty(key) + (sel ? " <dark_gray>(current)" : "")),
                mm("<gray>Trim pattern"), W, (pl, v) -> {
                    setTrim(pl, ap.settings().trimMaterial, key);
                    armorTrims(pl);
                }));
        }
        buttons.add(d.button(p, mm("<gray>← Back"), null, W, (pl, v) -> armorTrims(pl)));
        p.showDialog(d.multi(mm("<aqua><bold>Trim Pattern"),
            List.of(text("<gray>Choose a trim pattern.")), List.of(), buttons, 2, close(p)));
    }

    private void setTrim(Player p, String materialKey, String patternKey) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        PlayerSettings s = ap.settings();
        s.trimMaterial = ArmorTrims.clean(materialKey);
        s.trimPattern = ArmorTrims.clean(patternKey);
        s.markDirty();
        plugin.profiles().saveSettings(ap);
        if (s.trimMaterial != null && s.trimPattern != null) {
            plugin.messages().send(p, "trim.updated",
                Messages.p("material", ArmorTrims.pretty(s.trimMaterial)), Messages.p("pattern", ArmorTrims.pretty(s.trimPattern)));
        } else if (s.trimMaterial == null && s.trimPattern == null) {
            plugin.messages().send(p, "trim.cleared");
        }
    }

    private static String orNone(String key) {
        String k = ArmorTrims.clean(key);
        return k == null ? "None" : ArmorTrims.pretty(k);
    }

    // =================================================================== match end

    public void matchEnd(Player p, Match m) {
        Participant me = m.participant(p.getUniqueId());
        if (me == null) return;
        boolean won = m.winner != null && me.team == m.winner;
        String head = m.winner == null ? "<yellow><bold>Draw" : won ? "<green><bold>Victory" : "<red><bold>Defeat";
        List<DialogBody> body = new ArrayList<>();
        body.add(text(head + " <dark_gray>· <white>" + m.score() + " <dark_gray>· <gray>" + MatchManager.formatDuration(System.currentTimeMillis() - m.createdAt)
            + "\n<gray>" + m.type.pretty + " · " + plain(m.kit.displayName) + " · " + m.format.name() + " · " + m.arena.name
            + "\n<gray>Winner: <white>" + (m.winner == null ? "nobody" : m.winner.names()) + (m.endReason.isEmpty() ? "" : " <dark_gray>(" + m.endReason + ")")));
        int acc = me.potAccuracy();
        body.add(text("<gray><bold>Your stats</bold>\n<gray>Hits <white>" + me.hits + "</white> · Best combo <white>" + me.maxCombo
            + "</white> · Kills <white>" + me.kills + "\n<gray>Damage dealt <white>" + String.format(Locale.ROOT, "%.1f", me.damageDealt / 2) + "❤</white> · taken <white>"
            + String.format(Locale.ROOT, "%.1f", me.damageTaken / 2) + "❤"
            + (me.potsThrown > 0 ? "\n<gray>Potions <white>" + me.potsThrown + "</white> · accuracy <white>" + (acc < 0 ? "-" : acc + "%") : "")
            + (me.pearls + me.gapples + me.totems + me.crystals > 0 ? "\n<gray>Pearls <white>" + me.pearls + "</white> · Gapples <white>" + me.gapples
                + "</white> · Totems <white>" + me.totems + "</white> · Crystals <white>" + me.crystals : "")));
        if (m.ranked() && me.eloBefore > 0) {
            int delta = me.eloAfter - me.eloBefore;
            body.add(text("<gray>Rating: " + Tier.of(me.eloAfter).mini() + " <white>" + me.eloAfter + " " + (delta >= 0 ? "<green>+" + delta : "<red>" + delta)));
        }
        if (m.isOneVsOne()) {
            Participant opp = m.opponentOf(me);
            body.add(text("<gray>" + opp.name + ": hits <white>" + opp.hits + "</white> · combo <white>" + opp.maxCombo + "</white> · dealt <white>"
                + String.format(Locale.ROOT, "%.1f", opp.damageDealt / 2) + "❤"));
        }
        List<ActionButton> buttons = new ArrayList<>();
        if (m.isOneVsOne() && Bukkit.getPlayer(m.opponentOf(me).uuid) != null)
            buttons.add(d.button(p, mm("<green><bold>Rematch"), mm("<gray>Same kit and format"), W, (pl, v) -> { pl.closeDialog(); plugin.duels().rematch(ap(pl)); }));
        buttons.add(d.button(p, mm("<aqua>View inventories"), null, W, (pl, v) -> {
            pl.closeDialog();
            MatchEndInventoryGui.open(plugin, pl, plugin.matches().inventories(m.id), 0);
        }));
        if (m.type == MatchType.RANKED_QUEUE || m.type == MatchType.CASUAL_QUEUE) {
            boolean ranked = m.type == MatchType.RANKED_QUEUE;
            buttons.add(d.button(p, mm("<gold>Queue again"), mm("<gray>" + (ranked ? "Ranked " : "Casual ") + plain(m.kit.displayName)), W, (pl, v) -> {
                pl.closeDialog();
                ApexPlayer a = ap(pl);
                if (a.inMatch() && a.match() == m) { a.match(null, null); plugin.lobby().send(pl, a); }
                String err = plugin.queues().join(a, m.kit, ranked);
                if (err != null) plugin.messages().send(pl, err);
            }));
        }
        buttons.add(d.button(p, mm("<white>Hub"), null, W, (pl, v) -> { pl.closeDialog(); pl.performCommand("hub"); }));
        p.showDialog(d.multi(mm(head), body, List.of(), buttons, 2, close(p)));
    }

    // =================================================================== practice

    /** Practice menu: pick a drill, bot difficulty and kit, then start a solo session. */
    public void practiceMenu(Player p) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        String def = PracticeService.kitIds().contains(ap.lastKit) ? ap.lastKit : "spear-mace";
        practiceMenu(p, def, PracticeService.Difficulty.NORMAL);
    }

    /** Practice menu with preselected kit/difficulty (also the return target after editing a layout). */
    public void practiceMenu(Player p, String kitId, PracticeService.Difficulty difficulty) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        var set = ap.settings();
        List<SingleOptionDialogInput.OptionEntry> diffs = new ArrayList<>();
        for (PracticeService.Difficulty df : PracticeService.Difficulty.values())
            diffs.add(SingleOptionDialogInput.OptionEntry.create(df.name().toLowerCase(Locale.ROOT), mm("<white>" + df.label), df == difficulty));
        List<SingleOptionDialogInput.OptionEntry> kitOpts = new ArrayList<>();
        String def = PracticeService.kitIds().contains(kitId) ? kitId
            : PracticeService.kitIds().contains(ap.lastKit) ? ap.lastKit : "spear-mace";
        for (String id : PracticeService.kitIds()) {
            Kit k = plugin.kits().get(id);
            if (k != null) {
                boolean edited = ap.profile().layouts.containsKey(k.id + ":0");
                kitOpts.add(SingleOptionDialogInput.OptionEntry.create(id, mm(k.displayName + (edited ? " <green>✎" : "")), id.equals(def)));
            }
        }
        List<DialogInput> inputs = List.of(
            DialogInput.singleOption("kit", mm("<gray>Kit"), kitOpts).width(WIDE).build(),
            DialogInput.singleOption("difficulty", mm("<gray>Bot difficulty"), diffs).width(WIDE).build());
        List<DialogBody> body = List.of(
            text("<gray>Train against a bot in your own arena — no Elo, no death screen. Technique stats become personal bests."),
            text("<aqua><bold>Spear Lunge</bold></aqua> <gray>· best <white>" + set.practiceBestLunges + "</white> lunges in a session\n"
                + "<gold><bold>Stun Slam</bold></gold> <gray>· best <white>" + set.practiceBestSlams + "</white> stun slams\n"
                + "<red><bold>Free Spar</bold></red> <gray>· a bot that strafes and hits back\n"
                + "<dark_gray>Sessions so far: <white>" + set.practiceSessions + "</white>\n"
                + "<dark_gray>Want your slots your way? <white>✎ Edit layout</white> <dark_gray>rearranges the selected kit (saved layouts apply in practice too)."));
        List<ActionButton> buttons = new ArrayList<>();
        for (PracticeDrill drill : PracticeDrill.values()) {
            buttons.add(d.button(p, mm("<white><bold>" + drill.label), mm(drill.blurb), W, (pl, v) -> {
                Kit k = plugin.kits().get(v.getText("kit"));
                if (k == null) return;
                pl.closeDialog();
                plugin.practice().start(ap(pl), drill, k, PracticeService.Difficulty.parse(v.getText("difficulty"), PracticeService.Difficulty.NORMAL));
            }));
        }
        if (!plugin.practice().isPracticing(p.getUniqueId())) {
            buttons.add(d.button(p, mm("<white>✎ <bold>Edit layout"), mm("<gray>Rearrange the selected kit's slots, then return here to start"), W, (pl, v) -> {
                Kit k = plugin.kits().get(v.getText("kit"));
                if (k == null) return;
                ApexPlayer apl = ap(pl);
                if (apl == null || apl.inMatch() || apl.queueEntry() != null || apl.state() == PlayerState.QUEUED || apl.state() == PlayerState.EDITING) {
                    plugin.messages().send(pl, "editor.busy");
                    return;
                }
                apl.practiceEditKit = k.id;
                apl.practiceEditDifficulty = v.getText("difficulty");
                apl.lastKit = k.id;
                pl.closeDialog();
                KitEditorGui.open(plugin, pl, apl, k);
            }));
        }
        if (plugin.practice().isPracticing(p.getUniqueId()))
            buttons.add(d.button(p, mm("<red>Stop current session"), null, W, (pl, v) -> { pl.closeDialog(); plugin.practice().stop(ap(pl), true); }));
        p.showDialog(d.multi(mm("<green><bold>Practice"), body, inputs, buttons, 1, close(p)));
    }

    // =================================================================== kit editor

    public void kitEditorSelect(Player p) {
        ApexPlayer ap = ap(p);
        if (ap == null) return;
        if (ap.inMatch() || ap.queueEntry() != null) { plugin.messages().send(p, "editor.busy"); return; }
        List<ActionButton> buttons = new ArrayList<>();
        for (KitCategory c : KitCategory.values()) {
            for (Kit k : plugin.kits().byCategory(c)) {
                boolean edited = ap.profile().layouts.containsKey(k.id + ":0");
                buttons.add(d.button(p, mm(k.displayName + (edited ? " <green>✎" : "")), mm(c.colour + c.pretty + "\n<gray>" + k.description + (edited ? "\n<green>Custom layout saved" : "")),
                    100, (pl, v) -> { pl.closeDialog(); KitEditorGui.open(plugin, pl, ap(pl), k); }));
            }
        }
        p.showDialog(d.multi(mm("<green><bold>Kit Editor"), List.of(text("<gray>Pick a kit to rearrange. <green>✎</green> = custom layout saved.")),
            List.of(), buttons, 3, close(p)));
    }

    // =================================================================== schematics (admin)

    public void schematicBrowser(Player p, String query, String tag) {
        SchematicService svc = plugin.schematics();
        boolean online = query != null && !query.isBlank();
        plugin.messages().send(p, online ? "schem.searching" : "schem.loading-local", Messages.p("query", query == null ? "" : query));
        if (online) {
            svc.search(query, tag).whenComplete((hits, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) return;
                if (err != null) { plugin.messages().send(p, "schem.error", Messages.p("error", rootMessage(err))); return; }
                List<Row> rows = new ArrayList<>();
                for (SchematicService.Hit h : hits) rows.add(new Row(h.entry().id(), h.entry().name() + " <dark_gray>by " + h.entry().author(), h.loaded(), h.error(), true, h.entry().license()));
                showBrowser(p, query, tag, rows);
            }));
        } else {
            svc.loadAll().whenComplete((list, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) return;
                if (err != null) { plugin.messages().send(p, "schem.error", Messages.p("error", rootMessage(err))); return; }
                List<Row> rows = new ArrayList<>();
                for (SchematicService.Loaded l : list) {
                    if (tag != null && !tag.isBlank() && !l.suggestedTags().contains(tag.toUpperCase(Locale.ROOT))) continue;
                    rows.add(new Row(l.name(), l.name(), l, null, false, ""));
                }
                showBrowser(p, null, tag, rows);
            }));
        }
    }

    private record Row(String id, String title, SchematicService.Loaded loaded, String error, boolean remote, String license) {}

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null && (t instanceof java.util.concurrent.CompletionException || t instanceof java.util.concurrent.ExecutionException)) t = t.getCause();
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    private void showBrowser(Player p, String query, String tag, List<Row> rows) {
        int min = plugin.cfg().minQualityScore;
        rows.sort(Comparator.comparingInt((Row r) -> r.loaded == null ? -1 : r.loaded.report().total()).reversed());
        List<ActionButton> buttons = new ArrayList<>();
        for (Row r : rows) {
            if (buttons.size() >= 30) break;
            if (r.loaded == null) {
                buttons.add(d.label(mm("<dark_gray>" + r.title + " — <red>" + (r.error == null ? "unavailable" : r.error)), WIDE));
                continue;
            }
            var rep = r.loaded.report();
            var g = r.loaded.grid();
            String colour = rep.total() >= min ? "<green>" : "<red>";
            StringBuilder tip = new StringBuilder("<white>" + rep.summary() + "\n<gray>" + g.sizeX + "×" + g.sizeY + "×" + g.sizeZ + " · " + g.blocks() + " blocks · " + g.format
                + "\n<gray>Symmetry " + rep.symmetry() + "/25 · Footprint " + rep.footprint() + "/25\n<gray>Palette " + rep.palette() + "/25 · Performance " + rep.performance() + "/25"
                + "\n<gray>Tags: <white>" + String.join(", ", r.loaded.suggestedTags()));
            if (!r.license.isBlank()) tip.append("\n<gray>License: <white>").append(r.license);
            for (int i = 0; i < Math.min(5, rep.reasons().size()); i++) tip.append("\n<dark_gray>• ").append(rep.reasons().get(i));
            String label = colour + rep.total() + "/100 " + rep.grade() + " <white>" + r.title;
            buttons.add(d.button(p, mm(label), mm(tip.toString()), WIDE, (pl, v) -> schematicActions(pl, r)));
        }
        if (buttons.isEmpty()) buttons.add(d.label(mm("<dark_gray>Nothing found"), WIDE));
        List<SingleOptionDialogInput.OptionEntry> tags = new ArrayList<>();
        tags.add(SingleOptionDialogInput.OptionEntry.create("any", mm("<gray>Any tag"), tag == null || tag.isBlank()));
        for (ArenaTag t : ArenaTag.values()) tags.add(SingleOptionDialogInput.OptionEntry.create(t.name().toLowerCase(Locale.ROOT), mm("<white>" + t.pretty), t.name().equalsIgnoreCase(tag)));
        List<DialogInput> inputs = List.of(
            DialogInput.text("query", mm("<gray>Search online catalogue (empty = local files)")).width(WIDE).maxLength(64).initial(query == null ? "" : query).build(),
            DialogInput.singleOption("tag", mm("<gray>Tag"), tags).width(WIDE).build());
        buttons.add(d.button(p, mm("<yellow>Search"), null, WIDE, (pl, v) -> {
            String t = v.getText("tag");
            schematicBrowser(pl, v.getText("query"), t == null || t.equals("any") ? null : t);
        }));
        String title = query == null ? "<gold><bold>Schematics · local" : "<gold><bold>Schematics · \"" + query + "\"";
        p.showDialog(d.multi(mm(title), List.of(text("<gray>Minimum quality to paste: <white>" + min + "/100</white>. Hover a row for its score breakdown."))
            , inputs, buttons, 1, close(p)));
    }

    private void schematicActions(Player p, Row r) {
        var rep = r.loaded.report();
        List<DialogBody> body = new ArrayList<>();
        StringBuilder sb = new StringBuilder("<white>" + rep.summary() + "\n<gray>" + r.loaded.grid().sizeX + "×" + r.loaded.grid().sizeY + "×" + r.loaded.grid().sizeZ
            + " · suggested tags: <white>" + String.join(", ", r.loaded.suggestedTags()));
        for (String reason : rep.reasons()) sb.append("\n<dark_gray>• <gray>").append(reason);
        body.add(text(sb.toString()));
        String suggestedName = SchematicService.safeName(r.loaded.name());
        List<DialogInput> inputs = List.of(
            DialogInput.text("name", mm("<gray>Save / arena name")).width(WIDE).maxLength(32).initial(suggestedName).build(),
            DialogInput.text("tags", mm("<gray>Arena tags (space separated)")).width(WIDE).maxLength(80).initial(String.join(" ", r.loaded.suggestedTags())).build());
        List<ActionButton> buttons = new ArrayList<>();
        if (r.remote) {
            buttons.add(d.button(p, mm("<green>Fetch & save"), mm("<gray>Download (verified) into schematics/"), W, (pl, v) -> {
                pl.closeDialog();
                pl.performCommand("apexpvp schem fetch " + r.id + " " + SchematicService.safeName(nz(v.getText("name"), suggestedName)));
            }));
        }
        buttons.add(d.button(p, mm("<gold>Paste as arena"), mm("<gray>Pastes on the arena grid with the tags above"), W, (pl, v) -> {
            pl.closeDialog();
            String name = SchematicService.safeName(nz(v.getText("name"), suggestedName));
            String tagsText = nz(v.getText("tags"), String.join(" ", r.loaded.suggestedTags()));
            String source = r.remote ? name : r.loaded.name();
            if (r.remote) {
                plugin.schematics().fetch(r.id, name).whenComplete((l, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (err != null) { plugin.messages().send(pl, "schem.error", Messages.p("error", rootMessage(err))); return; }
                    pl.performCommand("apexpvp schem paste " + l.name() + " " + name + " " + tagsText);
                }));
            } else {
                pl.performCommand("apexpvp schem paste " + source + " " + name + " " + tagsText);
            }
        }));
        buttons.add(d.button(p, mm("<gray>← Back"), null, W, (pl, v) -> schematicBrowser(pl, null, null)));
        p.showDialog(d.multi(mm("<gold><bold>" + plain(r.title)), body, inputs, buttons, 2, close(p)));
    }

    private static String nz(String s, String def) { return s == null || s.isBlank() ? def : s.trim(); }
}
