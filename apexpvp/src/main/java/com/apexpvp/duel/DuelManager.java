package com.apexpvp.duel;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.config.Messages;
import com.apexpvp.kit.Kit;
import com.apexpvp.match.MatchFormat;
import com.apexpvp.match.MatchType;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** /duel, /accept, /decline and /rematch. Requests are keyed by target, then sender. */
public final class DuelManager {
    private final ApexPvP plugin;
    private final Map<UUID, Map<UUID, DuelRequest>> incoming = new HashMap<>();

    public DuelManager(ApexPvP plugin) { this.plugin = plugin; }

    public Collection<DuelRequest> incoming(UUID target) {
        Map<UUID, DuelRequest> m = incoming.get(target);
        if (m == null) return List.of();
        m.values().removeIf(DuelRequest::expired);
        return List.copyOf(m.values());
    }

    /** Sends a duel. In a party, the leader challenges another party's leader (party vs party). */
    public void send(ApexPlayer from, Player target, Kit kit, MatchFormat format, String arena) {
        Player p = from.player();
        ApexPlayer t = plugin.profiles().get(target.getUniqueId());
        if (t == null || target.equals(p)) { plugin.messages().send(p, "duel.self"); return; }
        if (from.inMatch()) { plugin.messages().send(p, "queue.busy"); return; }
        if (t.inMatch()) { plugin.messages().send(p, "duel.target-busy", Messages.p("player", target.getName())); return; }
        if (!t.settings().duelRequests) { plugin.messages().send(p, "duel.disabled", Messages.p("player", target.getName())); return; }
        if (plugin.arenas().count(kit) == 0) { plugin.messages().send(p, "queue.no-arenas"); return; }
        boolean partyDuel = from.party() != null || t.party() != null;
        if (partyDuel) {
            if (from.party() == null || t.party() == null) { plugin.messages().send(p, "duel.party-mismatch"); return; }
            if (from.party() == t.party()) { plugin.messages().send(p, "duel.same-party"); return; }
            if (!from.party().isLeader(from.uuid())) { plugin.messages().send(p, "party.not-leader"); return; }
            if (!t.party().isLeader(t.uuid())) { plugin.messages().send(p, "duel.target-not-leader", Messages.p("player", target.getName())); return; }
        }
        long exp = System.currentTimeMillis() + plugin.cfg().duelRequestSeconds * 1000L;
        DuelRequest req = new DuelRequest(from.uuid(), p.getName(), target.getUniqueId(), kit, format, arena, partyDuel, exp);
        incoming.computeIfAbsent(target.getUniqueId(), k -> new LinkedHashMap<>()).put(from.uuid(), req);
        plugin.messages().send(p, "duel.sent", Messages.p("player", target.getName()), Messages.mini("kitname", kit.displayName), Messages.p("format", format.name()));
        Component accept = plugin.messages().get("duel.accept-button").clickEvent(ClickEvent.runCommand("/accept " + p.getName()))
            .hoverEvent(HoverEvent.showText(Component.text("/accept " + p.getName())));
        Component deny = plugin.messages().get("duel.decline-button").clickEvent(ClickEvent.runCommand("/decline " + p.getName()))
            .hoverEvent(HoverEvent.showText(Component.text("/decline " + p.getName())));
        plugin.messages().send(target, partyDuel ? "duel.received-party" : "duel.received", Messages.p("player", p.getName()),
            Messages.mini("kitname", kit.displayName), Messages.p("format", format.name()), Messages.c("accept", accept), Messages.c("decline", deny),
            Messages.p("seconds", plugin.cfg().duelRequestSeconds), Messages.p("size", from.party() == null ? 1 : from.party().size()));
        if (t.settings().sounds) target.playSound(target.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f, 1.2f);
    }

    public DuelRequest find(UUID target, String senderName) {
        Map<UUID, DuelRequest> m = incoming.get(target);
        if (m == null) return null;
        m.values().removeIf(DuelRequest::expired);
        if (senderName == null) {
            DuelRequest last = null;
            for (DuelRequest r : m.values()) last = r;
            return last;
        }
        for (DuelRequest r : m.values()) if (r.senderName().equalsIgnoreCase(senderName)) return r;
        return null;
    }

    public void accept(ApexPlayer target, String senderName) {
        Player p = target.player();
        DuelRequest r = find(target.uuid(), senderName);
        if (r == null) { plugin.messages().send(p, "duel.no-request"); return; }
        incoming.get(target.uuid()).remove(r.sender());
        ApexPlayer from = plugin.profiles().get(r.sender());
        if (from == null || from.player() == null) { plugin.messages().send(p, "general.player-not-found", Messages.p("player", r.senderName())); return; }
        if (from.inMatch()) { plugin.messages().send(p, "duel.target-busy", Messages.p("player", r.senderName())); return; }
        List<List<ApexPlayer>> sides;
        MatchType type;
        if (r.partyDuel()) {
            if (from.party() == null || target.party() == null) { plugin.messages().send(p, "duel.party-mismatch"); return; }
            List<ApexPlayer> a = plugin.parties().ready(from.party(), from.player());
            List<ApexPlayer> b = plugin.parties().ready(target.party(), p);
            if (a == null || b == null || a.isEmpty() || b.isEmpty()) return;
            sides = List.of(a, b);
            type = MatchType.PARTY_VS_PARTY;
        } else {
            sides = List.of(List.of(from), List.of(target));
            type = MatchType.DUEL;
        }
        String arenaPref = r.arena();
        if (arenaPref == null) {
            ApexPlayer sender = plugin.profiles().get(r.sender());
            if (sender != null) arenaPref = sender.preferredMap;
        }
        String err = plugin.matches().start(type, r.kit(), sides, r.format(), arenaPref);
        if (err != null) { plugin.messages().send(p, err); plugin.messages().send(from.player(), err); }
    }

    public void decline(ApexPlayer target, String senderName) {
        Player p = target.player();
        DuelRequest r = find(target.uuid(), senderName);
        if (r == null) { plugin.messages().send(p, "duel.no-request"); return; }
        incoming.get(target.uuid()).remove(r.sender());
        plugin.messages().send(p, "duel.declined", Messages.p("player", r.senderName()));
        Player s = Bukkit.getPlayer(r.sender());
        if (s != null) plugin.messages().send(s, "duel.was-declined", Messages.p("player", p.getName()));
    }

    /** /rematch: sends (or accepts, if the opponent already asked) a duel with the last match's settings. */
    public void rematch(ApexPlayer ap) {
        Player p = ap.player();
        if (ap.rematchOpponent == null || System.currentTimeMillis() > ap.rematchUntil) { plugin.messages().send(p, "duel.no-rematch"); return; }
        Player opp = Bukkit.getPlayer(ap.rematchOpponent);
        Kit kit = plugin.kits().get(ap.rematchKit);
        if (opp == null || kit == null) { plugin.messages().send(p, "duel.no-rematch"); return; }
        DuelRequest theirs = find(ap.uuid(), opp.getName());
        if (theirs != null) { accept(ap, opp.getName()); return; }
        if (ap.inMatch() && ap.match().state != com.apexpvp.match.MatchState.ENDING) { plugin.messages().send(p, "queue.busy"); return; }
        ApexPlayer oap = plugin.profiles().get(opp.getUniqueId());
        if (oap == null) { plugin.messages().send(p, "duel.no-rematch"); return; }
        long exp = System.currentTimeMillis() + plugin.cfg().duelRequestSeconds * 1000L;
        MatchFormat f = MatchFormat.parse(ap.rematchFormat, MatchFormat.BO1);
        incoming.computeIfAbsent(opp.getUniqueId(), k -> new LinkedHashMap<>())
            .put(ap.uuid(), new DuelRequest(ap.uuid(), p.getName(), opp.getUniqueId(), kit, f, null, false, exp));
        plugin.messages().send(p, "duel.rematch-sent", Messages.p("player", opp.getName()));
        Component accept = plugin.messages().get("duel.accept-button").clickEvent(ClickEvent.runCommand("/rematch"));
        plugin.messages().send(opp, "duel.rematch-received", Messages.p("player", p.getName()), Messages.mini("kitname", kit.displayName), Messages.c("accept", accept));
    }

    public void clearRequests(UUID u) {
        incoming.remove(u);
        for (Map<UUID, DuelRequest> m : incoming.values()) m.remove(u);
    }

    public void tick() {
        for (Map<UUID, DuelRequest> m : incoming.values()) m.values().removeIf(DuelRequest::expired);
        incoming.values().removeIf(Map::isEmpty);
    }

    public void clear() { incoming.clear(); }
}
