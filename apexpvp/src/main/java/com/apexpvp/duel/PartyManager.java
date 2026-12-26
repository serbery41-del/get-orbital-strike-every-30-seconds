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

/** Party lifecycle and party events: split (two random halves) and FFA. */
public final class PartyManager {
    private final ApexPvP plugin;
    private final Map<Integer, Party> parties = new HashMap<>();

    public PartyManager(ApexPvP plugin) { this.plugin = plugin; }

    public Collection<Party> all() { return Collections.unmodifiableCollection(parties.values()); }

    private ApexPlayer ap(UUID u) { return plugin.profiles().get(u); }

    public void broadcast(Party party, String key, net.kyori.adventure.text.minimessage.tag.resolver.TagResolver... tags) {
        for (UUID u : party.members()) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) plugin.messages().send(p, key, tags);
        }
    }

    public Party create(ApexPlayer leader) {
        Player p = leader.player();
        if (leader.party() != null) { plugin.messages().send(p, "party.already"); return null; }
        if (leader.queueEntry() != null) plugin.queues().leave(leader, true);
        Party party = new Party(leader.uuid());
        parties.put(party.id, party);
        leader.party(party);
        leader.sidebarDirty = true;
        plugin.messages().send(p, "party.created");
        plugin.lobby().refreshVisibility();
        return party;
    }

    public void invite(ApexPlayer from, Player target) {
        Player p = from.player();
        Party party = from.party();
        if (party == null) party = create(from);
        if (party == null) return;
        if (!party.isLeader(from.uuid())) { plugin.messages().send(p, "party.not-leader"); return; }
        ApexPlayer t = ap(target.getUniqueId());
        if (t == null || target.equals(p)) { plugin.messages().send(p, "general.player-not-found", Messages.p("player", target.getName())); return; }
        if (t.party() != null) { plugin.messages().send(p, "party.target-in-party", Messages.p("player", target.getName())); return; }
        if (!t.settings().partyInvites) { plugin.messages().send(p, "party.invites-disabled", Messages.p("player", target.getName())); return; }
        if (party.size() >= plugin.cfg().partyMaxSize) { plugin.messages().send(p, "party.full"); return; }
        party.invite(target.getUniqueId(), System.currentTimeMillis() + plugin.cfg().partyInviteSeconds * 1000L);
        plugin.messages().send(p, "party.invite-sent", Messages.p("player", target.getName()));
        Component accept = plugin.messages().get("party.invite-accept-button")
            .clickEvent(ClickEvent.runCommand("/party accept " + p.getName()))
            .hoverEvent(HoverEvent.showText(Component.text("/party accept " + p.getName())));
        plugin.messages().send(target, "party.invite-received", Messages.p("player", p.getName()), Messages.c("accept", accept),
            Messages.p("seconds", plugin.cfg().partyInviteSeconds));
    }

    public void accept(ApexPlayer who, Player leaderPlayer) {
        Player p = who.player();
        ApexPlayer leader = ap(leaderPlayer.getUniqueId());
        Party party = leader == null ? null : leader.party();
        if (party == null || !party.invited(who.uuid())) { plugin.messages().send(p, "party.no-invite"); return; }
        join(who, party);
    }

    public void join(ApexPlayer who, Party party) {
        Player p = who.player();
        if (who.party() != null) { plugin.messages().send(p, "party.already"); return; }
        if (who.inMatch()) { plugin.messages().send(p, "queue.busy"); return; }
        if (party.size() >= plugin.cfg().partyMaxSize) { plugin.messages().send(p, "party.full"); return; }
        if (who.queueEntry() != null) plugin.queues().leave(who, true);
        party.add(who.uuid());
        who.party(party);
        who.sidebarDirty = true;
        broadcast(party, "party.joined", Messages.p("player", who.name()));
        plugin.lobby().refreshVisibility();
    }

    public void leave(ApexPlayer who, boolean quietly) {
        Party party = who.party();
        if (party == null) { if (!quietly) plugin.messages().send(who.player(), "party.none"); return; }
        boolean wasLeader = party.isLeader(who.uuid());
        who.party(null);
        who.sidebarDirty = true;
        boolean empty = party.remove(who.uuid());
        Player p = who.player();
        if (p != null && !quietly) plugin.messages().send(p, "party.left");
        if (empty || party.size() < 1) { parties.remove(party.id); }
        else {
            broadcast(party, "party.member-left", Messages.p("player", who.name()));
            if (wasLeader) broadcast(party, "party.new-leader", Messages.p("player", nameOf(party.leader())));
        }
        plugin.lobby().refreshVisibility();
    }

    public void kick(ApexPlayer leader, String name) {
        Party party = leader.party();
        Player p = leader.player();
        if (party == null) { plugin.messages().send(p, "party.none"); return; }
        if (!party.isLeader(leader.uuid())) { plugin.messages().send(p, "party.not-leader"); return; }
        for (UUID u : party.members()) {
            if (u.equals(leader.uuid()) || !nameOf(u).equalsIgnoreCase(name)) continue;
            ApexPlayer t = ap(u);
            party.remove(u);
            if (t != null) { t.party(null); t.sidebarDirty = true; }
            Player tp = Bukkit.getPlayer(u);
            if (tp != null) plugin.messages().send(tp, "party.kicked");
            broadcast(party, "party.member-kicked", Messages.p("player", name));
            plugin.lobby().refreshVisibility();
            return;
        }
        plugin.messages().send(p, "general.player-not-found", Messages.p("player", name));
    }

    public void disband(ApexPlayer leader) {
        Party party = leader.party();
        Player p = leader.player();
        if (party == null) { plugin.messages().send(p, "party.none"); return; }
        if (!party.isLeader(leader.uuid())) { plugin.messages().send(p, "party.not-leader"); return; }
        broadcast(party, "party.disbanded");
        for (UUID u : new ArrayList<>(party.members())) {
            ApexPlayer t = ap(u);
            if (t != null) { t.party(null); t.sidebarDirty = true; }
        }
        parties.remove(party.id);
        plugin.lobby().refreshVisibility();
    }

    public void transfer(ApexPlayer leader, String name) {
        Party party = leader.party();
        Player p = leader.player();
        if (party == null) { plugin.messages().send(p, "party.none"); return; }
        if (!party.isLeader(leader.uuid())) { plugin.messages().send(p, "party.not-leader"); return; }
        for (UUID u : party.members()) {
            if (nameOf(u).equalsIgnoreCase(name) && !u.equals(leader.uuid())) {
                party.leader(u);
                broadcast(party, "party.new-leader", Messages.p("player", nameOf(u)));
                return;
            }
        }
        plugin.messages().send(p, "general.player-not-found", Messages.p("player", name));
    }

    public String nameOf(UUID u) {
        ApexPlayer a = ap(u);
        if (a != null) return a.name();
        String n = Bukkit.getOfflinePlayer(u).getName();
        return n == null ? u.toString().substring(0, 8) : n;
    }

    /** Online, idle members ready for a party event; reports the first problem to the leader. */
    public List<ApexPlayer> ready(Party party, Player leader) {
        List<ApexPlayer> out = new ArrayList<>();
        for (UUID u : party.members()) {
            ApexPlayer a = ap(u);
            if (a == null || a.player() == null) continue;
            if (a.inMatch()) { plugin.messages().send(leader, "party.member-busy", Messages.p("player", a.name())); return null; }
            out.add(a);
        }
        return out;
    }

    public void startEvent(ApexPlayer leader, Kit kit, boolean ffa) {
        Party party = leader.party();
        Player p = leader.player();
        if (party == null) { plugin.messages().send(p, "party.none"); return; }
        if (!party.isLeader(leader.uuid())) { plugin.messages().send(p, "party.not-leader"); return; }
        List<ApexPlayer> members = ready(party, p);
        if (members == null) return;
        if (members.size() < 2) { plugin.messages().send(p, "party.need-two"); return; }
        Collections.shuffle(members);
        List<List<ApexPlayer>> sides = new ArrayList<>();
        if (ffa) {
            for (ApexPlayer a : members) sides.add(List.of(a));
        } else {
            int half = (members.size() + 1) / 2;
            sides.add(new ArrayList<>(members.subList(0, half)));
            sides.add(new ArrayList<>(members.subList(half, members.size())));
        }
        String err = plugin.matches().start(ffa ? MatchType.PARTY_FFA : MatchType.PARTY_SPLIT, kit, sides, MatchFormat.BO1, leader.preferredMap);
        if (err != null) plugin.messages().send(p, err);
    }

    public void quit(ApexPlayer ap) {
        if (ap.party() != null) leave(ap, true);
    }

    public void tick() {
        for (Party p : parties.values()) p.purgeInvites();
    }

    public void clear() {
        for (Party party : parties.values()) for (UUID u : party.members()) { ApexPlayer a = ap(u); if (a != null) a.party(null); }
        parties.clear();
    }
}
