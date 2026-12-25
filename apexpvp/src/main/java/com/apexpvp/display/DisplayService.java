package com.apexpvp.display;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import com.apexpvp.config.Messages;
import com.apexpvp.kit.Kit;
import com.apexpvp.match.Match;
import com.apexpvp.match.MatchManager;
import com.apexpvp.match.MatchState;
import com.apexpvp.match.Participant;
import com.apexpvp.match.Team;
import com.apexpvp.queue.QueueEntry;
import com.apexpvp.rank.Tier;
import com.apexpvp.storage.KitRating;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;

/**
 * Sidebar (dirty-flag, every {@code scoreboard-ticks}), tab list header/footer ({@code tablist-ticks}), health
 * indicators, action-bar HP/combo, client-side damage numbers and kill effects (spec section 4).
 */
public final class DisplayService {
    private final ApexPvP plugin;
    private final Component[] hpCache = new Component[400];
    private record DamageMark(TextDisplay display, long expiresAt) {}
    private final ArrayDeque<DamageMark> damageNumbers = new ArrayDeque<>();
    private long tickClock;
    private BukkitTask boardTask, tabTask;
    private final List<String> lines = new ArrayList<>(15);
    private final Set<String> keep = new HashSet<>();
    /** MiniMessage-stripped kit names, parsed once per kit instead of on every sidebar rebuild. */
    private final Map<String, String> plainCache = new HashMap<>();
    /** Lobby counters computed once per board pass and shared by every player's sidebar. */
    private int passOnline, passFighting, passQueued;
    /** Last (online, fighting, queued, ping/10, tps*10) each player's tab header/footer was rendered for. */
    private final Map<UUID, int[]> tabCache = new HashMap<>();

    public DisplayService(ApexPvP plugin) { this.plugin = plugin; }

    public void start() {
        boardTask = Bukkit.getScheduler().runTaskTimer(plugin, this::boardTick, 20L, Math.max(2, plugin.cfg().scoreboardTicks));
        tabTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tabTick, 20L, Math.max(10, plugin.cfg().tablistTicks));
    }

    /** Config reload: forget cached health text and re-apply toggles. */
    public void reload() {
        Arrays.fill(hpCache, null);
        plainCache.clear();
        footerSource = null;
        for (ApexPlayer ap : plugin.profiles().online()) {
            Player p = ap.player();
            if (p != null) applySettings(p, ap);
        }
    }

    public void attach(Player p, ApexPlayer ap) {
        PlayerBoard b = new PlayerBoard(p);
        ap.board(b);
        applySettings(p, ap);
        ap.sidebarDirty = ap.hpDirty = ap.tabDirty = true;
    }

    public void detach(Player p, ApexPlayer ap) {
        if (ap.board() != null) ap.board().dispose(p);
        ap.board(null);
        String name = p.getName();
        tabCache.remove(ap.uuid());
        for (ApexPlayer other : plugin.profiles().online()) if (other.board() != null) other.board().forgetHealth(name);
    }

    /** Re-applies toggles after /settings or a config reload. */
    public void applySettings(Player p, ApexPlayer ap) {
        PlayerBoard b = ap.board();
        if (b == null) return;
        b.showSidebar(ap.settings().sidebar);
        b.healthIndicators(plugin.cfg().healthIndicatorsEnabled && ap.settings().healthIndicators);
        b.tabHealth(ap.settings().tablistHp);
        ap.sidebarDirty = true;
    }

    // ------------------------------------------------------------------ health text

    /** Health + absorption in half hearts (one decimal of hearts rounded to .5). */
    public static int halfHearts(Player p) { return (int) Math.round(p.getHealth() + p.getAbsorptionAmount()); }

    public Component healthComponent(int halfHearts) {
        int i = Math.max(0, Math.min(hpCache.length - 1, halfHearts));
        Component c = hpCache[i];
        if (c == null) {
            String hearts = (i % 2 == 0) ? Integer.toString(i / 2) + ".0" : (i / 2) + ".5";
            c = hpCache[i] = Messages.mm(plugin.cfg().healthFormat, Messages.p("hp", hearts), Messages.mini("colour", colour(i)));
        }
        return c;
    }

    private static String colour(int halfHearts) {
        if (halfHearts > 14) return "<green>";
        if (halfHearts > 8) return "<yellow>";
        return "<red>";
    }

    public static String hearts(Player p) {
        // Integer math instead of String.format: this runs for every sidebar line of every viewer.
        int tenths = (int) Math.round((p.getHealth() + p.getAbsorptionAmount()) * 5.0);
        return tenths / 10 + "." + tenths % 10;
    }

    // ------------------------------------------------------------------ periodic

    private long lastBoardSecond = -1;

    private void boardTick() {
        tickClock += Math.max(2, plugin.cfg().scoreboardTicks);
        while (!damageNumbers.isEmpty() && damageNumbers.peekFirst().expiresAt() <= tickClock) {
            TextDisplay d = damageNumbers.pollFirst().display();
            if (d.isValid()) d.remove();
        }
        Collection<ApexPlayer> all = plugin.profiles().online();
        passOnline = Bukkit.getOnlinePlayers().size();
        passFighting = plugin.matches().playersInMatches();
        passQueued = plugin.queues().total();
        // Rebuilds are dirty-gated: damage/heals refresh instantly via refreshPlayer, settings and
        // timers mark players dirty, and everyone gets one catch-all rebuild per second.
        long nowSec = System.currentTimeMillis() / 1000;
        boolean freshSecond = nowSec != lastBoardSecond;
        if (freshSecond) lastBoardSecond = nowSec;
        for (ApexPlayer ap : all) {
            Player p = ap.player();
            if (p == null || ap.board() == null) continue;
            if (!freshSecond && !ap.hpDirty && !ap.sidebarDirty) continue;
            updateHealthIndicators(p, ap);
            if (ap.settings().sidebar) {
                buildSidebar(p, ap);
                ap.board().lines(lines);
            }
            if (ap.settings().actionBar && ap.inMatch() && ap.match().state == MatchState.FIGHTING) actionBar(p, ap);
        }
        for (ApexPlayer ap : all) { ap.hpDirty = false; ap.sidebarDirty = false; }
    }

    private void updateHealthIndicators(Player viewer, ApexPlayer ap) {
        PlayerBoard b = ap.board();
        if (!b.healthIndicatorsOn()) return;
        Match m = ap.inMatch() ? ap.match() : ap.spectating();
        keep.clear();
        if (m != null) {
            for (Participant part : m.participants.values()) {
                if (part.left || !part.alive) continue;
                Player t = Bukkit.getPlayer(part.uuid);
                if (t == null) continue;
                keep.add(t.getName());
                int hh = halfHearts(t);
                b.health(t, hh, healthComponent(hh));
            }
        }
        b.retainHealth(keep);
    }

    private void actionBar(Player p, ApexPlayer ap) {
        Participant me = ap.participant();
        Match m = ap.match();
        Participant opp = m.isOneVsOne() ? m.opponentOf(me) : null;
        Player op = opp == null ? null : Bukkit.getPlayer(opp.uuid);
        String key = op == null ? "display.actionbar-team" : "display.actionbar";
        p.sendActionBar(plugin.messages().get(key, Messages.p("hp", hearts(p)), Messages.p("combo", me.combo),
            Messages.p("opp_hp", op == null ? "-" : hearts(op)), Messages.p("hits", me.boxingHits),
            Messages.p("need", m.kit.rules.boxingHits())));
    }

    private void buildSidebar(Player p, ApexPlayer ap) {
        lines.clear();
        PlayerBoard b = ap.board();
        String server = plugin.cfg().serverName;
        if (ap.inMatch()) {
            Match m = ap.match();
            b.title("<gradient:#ff5f6d:#ffc371><bold>" + plain(m.kit) + "</bold></gradient>");
            lines.add("<dark_gray>" + m.type.pretty + " · " + m.format.name());
            lines.add("");
            if (m.isOneVsOne()) {
                Participant me = ap.participant(), opp = m.opponentOf(me);
                Player op = Bukkit.getPlayer(opp.uuid);
                lines.add("<gray>Opponent: <white>" + opp.name);
                lines.add("<gray>Their HP: " + (op == null || !opp.alive ? "<dark_gray>-" : "<red>❤ <white>" + hearts(op)));
                lines.add("<gray>Ping: <green>" + p.getPing() + "ms <dark_gray>/ <yellow>" + (op == null ? "-" : op.getPing() + "ms"));
                lines.add("");
                lines.add("<gray>Score: <white>" + m.score());
                if (m.kit.rules.boxing()) lines.add("<gray>Hits: <green>" + me.boxingHits + " <dark_gray>/ <red>" + opp.boxingHits + " <dark_gray>(" + m.kit.rules.boxingHits() + ")");
                else lines.add("<gray>Combo: <gold>" + me.combo + " <dark_gray>(best " + me.maxCombo + ")");
            } else {
                for (Team t : m.teams) {
                    int alive = 0;
                    for (Participant x : t.members) if (x.alive && !x.left) alive++;
                    String mark = t == ap.participant().team ? "<green>" : "<red>";
                    lines.add(mark + "Team " + (t.index + 1) + " <gray>" + alive + "/" + t.members.size() + " alive <dark_gray>[" + t.roundWins + "]");
                    if (lines.size() > 9) break;
                }
                lines.add("");
                lines.add("<gray>Kills: <white>" + ap.participant().kills);
            }
            lines.add("<gray>Time: <white>" + MatchManager.formatDuration(m.elapsedMillis()));
            if (m.state == MatchState.COUNTDOWN) lines.add("<yellow>Starting in " + Math.max(0, m.countdown + 1) + "…");
            else if (m.state == MatchState.ROUND_RESET) lines.add("<aqua>Resetting arena…");
        } else if (ap.spectating() != null) {
            Match m = ap.spectating();
            b.title("<gradient:#89f7fe:#66a6ff><bold>Spectating</bold></gradient>");
            lines.add("<gray>" + m.title());
            lines.add("<gray>Kit: <white>" + plain(m.kit));
            lines.add("");
            int shown = 0;
            for (Participant x : m.participants.values()) {
                if (shown++ >= 8) break;
                Player t = Bukkit.getPlayer(x.uuid);
                lines.add((x.alive && !x.left ? "<white>" : "<dark_gray><st>") + x.name + "</st> <red>" + (t == null || !x.alive ? "" : "❤ " + hearts(t)));
            }
            lines.add("");
            lines.add("<gray>Score: <white>" + m.score() + " <dark_gray>· " + MatchManager.formatDuration(m.elapsedMillis()));
        } else if (ap.state() == PlayerState.QUEUED && ap.queueEntry() != null) {
            QueueEntry q = ap.queueEntry();
            b.title("<gradient:#f7971e:#ffd200><bold>In Queue</bold></gradient>");
            lines.add("<gray>" + (q.ranked ? "<gold>Ranked" : "<aqua>Casual") + " <dark_gray>· <white>" + plain(q.kit));
            lines.add("");
            lines.add("<gray>Waiting: <white>" + MatchManager.formatDuration(System.currentTimeMillis() - q.joinedAt));
            if (q.ranked) {
                lines.add("<gray>Your Elo: <white>" + q.elo);
                lines.add("<gray>Range: <yellow>±" + q.range);
            }
            lines.add("<gray>Ping limit: <white>" + (ap.settings().maxPing == 0 ? "Unlimited" : ap.settings().maxPing + "ms"));
            lines.add("");
            lines.add("<gray>Queued: <white>" + plugin.queues().size(q.kit, q.ranked) + " <dark_gray>in this queue");
        } else if (plugin.practice() != null && plugin.practice().isPracticing(ap.uuid())) {
            b.title("<gradient:#7cf29c:#2bb673><bold>Practice</bold></gradient>");
            for (String l : plugin.practice().sidebarLines(ap)) lines.add(l);
        } else if (ap.state() == PlayerState.EDITING) {
            b.title("<gradient:#a8ff78:#78ffd6><bold>Kit Editor</bold></gradient>");
            Kit k = plugin.kits().get(ap.editingKit());
            lines.add("<gray>Editing: <white>" + (k == null ? "-" : plain(k)));
            lines.add("");
            lines.add("<gray>Drag items, then use");
            lines.add("<green>Save<gray>, <yellow>Reset<gray> or a preset.");
        } else {
            b.title(server);
            lines.add("<gray>Online: <white>" + passOnline);
            lines.add("<gray>Fighting: <white>" + passFighting);
            lines.add("<gray>Queueing: <white>" + passQueued);
            lines.add("");
            Kit k = plugin.kits().get(ap.lastKit);
            if (k != null) {
                KitRating r = ap.profile().rating(k.id, plugin.cfg().defaultElo);
                lines.add("<gray>" + plain(k) + ": " + r.tier().mini() + " <white>" + r.elo);
            }
            int g = ap.profile().globalElo(plugin.cfg().defaultElo);
            lines.add("<gray>Global: " + Tier.of(g).mini() + " <white>" + g);
            lines.add("<gray>Wins: <green>" + ap.profile().wins + " <gray>Kills: <red>" + ap.profile().kills);
            if (ap.party() != null) {
                lines.add("");
                lines.add("<gray>Party: <light_purple>" + ap.party().size() + "/" + plugin.cfg().partyMaxSize);
            }
        }
        lines.add("");
        lines.add(footer(server));
        ap.sidebarDirty = false;
    }

    private String footerSource, footerLine;

    private String footer(String server) {
        if (!server.equals(footerSource)) {
            footerSource = server;
            footerLine = "<dark_gray>" + net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(Messages.mm(server)).toLowerCase(Locale.ROOT);
        }
        return footerLine;
    }

    private String plain(Kit k) {
        String cached = plainCache.get(k.id);
        if (cached == null) {
            cached = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(Messages.mm(k.displayName));
            plainCache.put(k.id, cached);
        }
        return cached;
    }

    private long lastTabSecond = -1;

    private void tabTick() {
        int online = Bukkit.getOnlinePlayers().size();
        int fighting = plugin.matches().playersInMatches();
        int queuedNow = plugin.queues().total();
        double tps = Math.min(20.0, Bukkit.getTPS()[0]);
        String tpsText = String.format(Locale.ROOT, "%.1f", tps);
        long nowSec = System.currentTimeMillis() / 1000;
        boolean freshSecond = nowSec != lastTabSecond;
        if (freshSecond) lastTabSecond = nowSec;
        for (ApexPlayer ap : plugin.profiles().online()) {
            Player p = ap.player();
            if (p == null) continue;
            if (!freshSecond && !ap.tabDirty) continue;
            // Skip the render + packet entirely when nothing visible changed (ping bucketed to 10 ms).
            int[] state = tabCache.computeIfAbsent(ap.uuid(), u -> new int[5]);
            int pingBucket = p.getPing() / 10;
            int tpsTenths = (int) Math.round(tps * 10);
            if (!ap.tabDirty && state[0] == online && state[1] == fighting && state[2] == queuedNow && state[3] == pingBucket && state[4] == tpsTenths) continue;
            state[0] = online; state[1] = fighting; state[2] = queuedNow; state[3] = pingBucket; state[4] = tpsTenths;
            p.sendPlayerListHeaderAndFooter(
                plugin.messages().get("display.tab-header", Messages.mini("server", plugin.cfg().serverName), Messages.p("online", online)),
                plugin.messages().get("display.tab-footer", Messages.p("fighting", fighting), Messages.p("queued", queuedNow),
                    Messages.p("ping", p.getPing()), Messages.p("tps", tpsText)));
            ap.tabDirty = false;
        }
    }

    // ------------------------------------------------------------------ hit feedback

    public void onHit(Player attacker, Player victim, double amount, Participant attackerPart) {
        ApexPlayer ap = plugin.profiles().get(attacker.getUniqueId());
        if (ap == null) return;
        if (ap.settings().damageNumbers && amount > 0.05) spawnDamageNumber(attacker, victim, amount, attackerPart.combo);
        // Feedback is instant: a landed hit never waits for the next board tick.
        refreshPlayer(attacker);
        refreshPlayer(victim);
    }

    /** Immediate per-player refresh after a hit or heal so HP, combo and nameplate hearts never lag. */
    public void refreshPlayer(Player p) {
        ApexPlayer ap = plugin.profiles().get(p.getUniqueId());
        if (ap == null || ap.board() == null) return;
        long tick = Bukkit.getCurrentTick();
        if (ap.lastRefreshTick == tick) return; // same-tick burst (sweep, multi-hit) already rebuilt this tick
        ap.lastRefreshTick = tick;
        updateHealthIndicators(p, ap);
        if (ap.settings().sidebar) {
            buildSidebar(p, ap);
            ap.board().lines(lines);
        }
        if (ap.settings().actionBar && ap.inMatch() && ap.match().state == MatchState.FIGHTING) actionBar(p, ap);
    }

    private void spawnDamageNumber(Player viewer, Player victim, double amount, int combo) {
        int max = plugin.cfg().maxDamageNumbers;
        while (damageNumbers.size() >= max) {
            DamageMark old = damageNumbers.pollFirst();
            if (old != null && old.display().isValid()) old.display().remove();
        }
        Location at = victim.getLocation().add((Math.random() - 0.5) * 0.8, victim.getHeight() + 0.85, (Math.random() - 0.5) * 0.8);
        String text = String.format(Locale.ROOT, "%.1f", amount / 2.0);
        Component c = plugin.messages().get(combo >= 3 ? "display.damage-combo" : "display.damage", Messages.p("damage", text), Messages.p("combo", combo));
        TextDisplay d = victim.getWorld().spawn(at, TextDisplay.class, t -> {
            t.setPersistent(false);
            t.setVisibleByDefault(false);
            t.text(c);
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setSeeThrough(true);
            t.setDefaultBackground(false);
            t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            t.setTeleportDuration(1);
        });
        viewer.showEntity(plugin, d);
        // No per-hit tasks: numbers spawn at their risen height and boardTick sweeps expiries.
        damageNumbers.addLast(new DamageMark(d, tickClock + Math.max(5, plugin.cfg().damageNumberTicks)));
    }

    public void killEffect(Player viewer, Location where) {
        viewer.spawnParticle(Particle.TOTEM_OF_UNDYING, where.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.35);
        viewer.spawnParticle(Particle.FLASH, where.clone().add(0, 1, 0), 1, 0, 0, 0, 0, Color.WHITE);
        viewer.playSound(where, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.PLAYERS, 0.35f, 1.6f);
    }

    public void shutdown() {
        if (boardTask != null) boardTask.cancel();
        if (tabTask != null) tabTask.cancel();
        for (DamageMark m : damageNumbers) if (m.display().isValid()) m.display().remove();
        damageNumbers.clear();
        for (ApexPlayer ap : plugin.profiles().online()) {
            Player p = ap.player();
            if (ap.board() != null) ap.board().dispose(p);
            ap.board(null);
        }
    }
}
