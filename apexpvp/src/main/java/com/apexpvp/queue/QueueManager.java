package com.apexpvp.queue;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.PlayerState;
import com.apexpvp.config.Messages;
import com.apexpvp.kit.Kit;
import com.apexpvp.match.MatchFormat;
import com.apexpvp.match.MatchType;
import com.apexpvp.rank.EloCalculator;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * Ranked and casual 1v1 queues. Ranked pairs within ±range (starting ±100, widening 50 every 5 s up to ±600) and
 * only if both players' pings fit each other's limit; casual pairs first-come-first-served under the same ping rule.
 */
public final class QueueManager {
    private final ApexPvP plugin;
    private final Map<String, List<QueueEntry>> ranked = new HashMap<>(), casual = new HashMap<>();
    private BukkitTask task;
    private boolean arenaWaiting;

    public QueueManager(ApexPvP plugin) { this.plugin = plugin; }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, Math.max(5, plugin.cfg().queueIntervalTicks));
    }

    private Map<String, List<QueueEntry>> map(boolean isRanked) { return isRanked ? ranked : casual; }

    public int size(Kit kit, boolean isRanked) {
        List<QueueEntry> l = map(isRanked).get(kit.id);
        return l == null ? 0 : l.size();
    }

    public int total() {
        int n = 0;
        for (List<QueueEntry> l : ranked.values()) n += l.size();
        for (List<QueueEntry> l : casual.values()) n += l.size();
        return n;
    }

    /** Returns null on success, otherwise a message key. */
    public String join(ApexPlayer ap, Kit kit, boolean isRanked) {
        Player p = ap.player();
        if (p == null) return "general.error";
        if (ap.inMatch() || ap.state() == PlayerState.MATCH) return "queue.busy";
        if (ap.state() == PlayerState.EDITING) return "queue.busy";
        if (ap.party() != null) return "queue.in-party";
        if (isRanked && !kit.ranked) return "queue.not-ranked";
        if (plugin.arenas().count(kit) == 0) return "queue.no-arenas";
        if (ap.spectating() != null) plugin.matches().removeSpectator(ap, false);
        leave(ap, false);
        int elo = ap.profile().rating(kit.id, plugin.cfg().defaultElo).elo;
        QueueEntry e = new QueueEntry(ap, kit, isRanked, elo, plugin.cfg().queueStart);
        map(isRanked).computeIfAbsent(kit.id, k -> new ArrayList<>()).add(e);
        ap.queueEntry(e);
        ap.state(PlayerState.QUEUED);
        ap.lastKit = kit.id;
        ap.sidebarDirty = true;
        plugin.lobby().giveQueueItems(p, ap);
        plugin.messages().send(p, "queue.joined", Messages.p("type", isRanked ? "Ranked" : "Casual"), Messages.mini("kitname", kit.displayName),
            Messages.p("count", size(kit, isRanked)));
        if (ap.settings().sounds) p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.4f);
        tick();
        return null;
    }

    public boolean leave(ApexPlayer ap, boolean announce) {
        QueueEntry e = ap.queueEntry();
        if (e == null) return false;
        List<QueueEntry> l = map(e.ranked).get(e.kit.id);
        if (l != null) l.remove(e);
        ap.queueEntry(null);
        if (ap.state() == PlayerState.QUEUED) ap.state(PlayerState.LOBBY);
        ap.sidebarDirty = true;
        Player p = ap.player();
        if (announce && p != null) {
            plugin.messages().send(p, "queue.left");
            plugin.lobby().giveLobbyItems(p, ap);
        }
        return true;
    }

    public void arenaFreed() {
        if (arenaWaiting) tick();
    }

    private void tick() {
        arenaWaiting = false;
        long now = System.currentTimeMillis();
        var c = plugin.cfg();
        for (List<QueueEntry> list : ranked.values()) {
            for (QueueEntry e : list) {
                int r = EloCalculator.searchRange(now - e.joinedAt, c.queueStart, c.queueStep, c.queueStepSeconds, c.queueMax);
                if (r != e.range) { e.range = r; e.player.sidebarDirty = true; }
            }
            match(list, true);
        }
        for (List<QueueEntry> list : casual.values()) match(list, false);
    }

    private void match(List<QueueEntry> list, boolean isRanked) {
        if (list.size() < 2) return;
        for (int i = 0; i < list.size(); i++) {
            QueueEntry a = list.get(i);
            QueueEntry best = null;
            int bestDiff = Integer.MAX_VALUE;
            for (int j = i + 1; j < list.size(); j++) {
                QueueEntry b = list.get(j);
                if (!pingOk(a, b)) continue;
                int diff = Math.abs(a.elo - b.elo);
                if (isRanked && (diff > a.range || diff > b.range)) continue;
                if (!isRanked) { best = b; break; }
                if (diff < bestDiff) { bestDiff = diff; best = b; }
            }
            if (best == null) continue;
            if (plugin.arenas().available(a.kit) == 0) { arenaWaiting = true; notifyWaiting(a, best); return; }
            list.remove(best);
            list.remove(a);
            a.player.queueEntry(null);
            best.player.queueEntry(null);
            a.player.state(PlayerState.LOBBY);
            best.player.state(PlayerState.LOBBY);
            MatchFormat fmt = MatchFormat.parse(isRanked ? plugin.cfg().rankedFormat : plugin.cfg().defaultFormat, MatchFormat.BO1);
            String pref = a.player.preferredMap != null ? a.player.preferredMap : best.player.preferredMap;
            String err = plugin.matches().start(isRanked ? MatchType.RANKED_QUEUE : MatchType.CASUAL_QUEUE, a.kit,
                List.of(List.of(a.player), List.of(best.player)), fmt, pref);
            if (err != null) {
                for (QueueEntry q : new QueueEntry[] {a, best}) {
                    Player p = q.player.player();
                    if (p == null) continue;
                    plugin.messages().send(p, err);
                    plugin.lobby().send(p, q.player);
                }
            }
            i--; // the next entry slid into index i; earlier entries already had their turn against a superset pool
            if (list.size() < 2) return;
        }
    }

    private void notifyWaiting(QueueEntry a, QueueEntry b) {
        long now = System.currentTimeMillis();
        for (QueueEntry q : new QueueEntry[] {a, b}) {
            if (now - q.player.lastActionBar < 1000) continue; // at most one warning per second per player
            q.player.lastActionBar = now;
            Player p = q.player.player();
            if (p != null) p.sendActionBar(plugin.messages().get("queue.waiting-arena"));
        }
    }

    /** Each player's max-ping setting (0 = unlimited) must accept the other's current ping. */
    private static boolean pingOk(QueueEntry a, QueueEntry b) {
        Player pa = a.player.player(), pb = b.player.player();
        if (pa == null || pb == null) return false;
        int la = a.player.settings().maxPing, lb = b.player.settings().maxPing;
        return (la == 0 || pb.getPing() <= la) && (lb == 0 || pa.getPing() <= lb);
    }

    public void removeAll() {
        for (List<QueueEntry> l : ranked.values()) for (QueueEntry e : l) e.player.queueEntry(null);
        for (List<QueueEntry> l : casual.values()) for (QueueEntry e : l) e.player.queueEntry(null);
        ranked.clear();
        casual.clear();
    }

    public void shutdown() {
        if (task != null) task.cancel();
        removeAll();
    }
}
