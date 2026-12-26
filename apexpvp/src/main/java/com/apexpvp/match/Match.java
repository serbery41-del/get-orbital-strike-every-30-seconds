package com.apexpvp.match;

import com.apexpvp.arena.Arena;
import com.apexpvp.arena.BlockSnapshot;
import com.apexpvp.kit.Kit;
import java.util.*;
import org.bukkit.World;
import org.bukkit.scheduler.BukkitTask;

/** One running match: teams, round state, the block snapshot of the current round and the spectators. */
public final class Match {
    public final long id;
    public final MatchType type;
    public final Kit kit;
    public final Arena arena;
    public final World world;
    public final MatchFormat format;
    public final List<Team> teams = new ArrayList<>();
    public final Map<UUID, Participant> participants = new LinkedHashMap<>();
    public final Set<UUID> spectators = new LinkedHashSet<>();
    public final BlockSnapshot snapshot = new BlockSnapshot();
    public final long createdAt = System.currentTimeMillis();

    public MatchState state = MatchState.COUNTDOWN;
    public int round;
    public int countdown;
    public long roundStartedAt, roundEndedAt;
    public Team winner;
    public String endReason = "";
    public boolean resetting, clean = true, finishDue;
    public BukkitTask countdownTask;
    public int eloChange;

    public Match(long id, MatchType type, Kit kit, Arena arena, World world, MatchFormat format) {
        this.id = id;
        this.type = type;
        this.kit = kit;
        this.arena = arena;
        this.world = world;
        this.format = format;
    }

    public boolean ranked() { return type.ranked(); }

    public Participant participant(UUID uuid) { return participants.get(uuid); }

    public boolean isOneVsOne() { return teams.size() == 2 && teams.get(0).members.size() == 1 && teams.get(1).members.size() == 1; }

    public Participant opponentOf(Participant p) {
        for (Participant o : participants.values()) if (o.team != p.team) return o;
        return null;
    }

    public List<Team> aliveTeams() {
        List<Team> out = new ArrayList<>(2);
        for (Team t : teams) if (t.anyAlive()) out.add(t);
        return out;
    }

    public List<Team> connectedTeams() {
        List<Team> out = new ArrayList<>(2);
        for (Team t : teams) if (t.anyConnected()) out.add(t);
        return out;
    }

    /** "2 - 1" style round score. */
    public String score() {
        StringBuilder sb = new StringBuilder();
        for (Team t : teams) { if (sb.length() > 0) sb.append(" - "); sb.append(t.roundWins); }
        return sb.toString();
    }

    public long elapsedMillis() { return System.currentTimeMillis() - createdAt; }

    public String title() {
        if (isOneVsOne()) return teams.get(0).members.get(0).name + " vs " + teams.get(1).members.get(0).name;
        if (teams.size() == 2) return teams.get(0).names() + " vs " + teams.get(1).names();
        return teams.size() + "-way FFA";
    }
}
